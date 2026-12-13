package com.agenticsystemdesign.supportagent.commerce;

import com.agenticsystemdesign.supportagent.AgentProperties.CommerceSettings.Endpoint;
import com.agenticsystemdesign.supportagent.commerce.Order.CarrierEvent;
import com.agenticsystemdesign.supportagent.commerce.Order.Line;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The retailer's commerce system, faked in-process over the {@code commerce} schema. Two things it does that a real
 * one would, and the support side relies on:
 * <ul>
 *   <li>its own invariant: a line is never refunded more than was paid (a conditional UPDATE and a check constraint);</li>
 *   <li>on the dedupe endpoint, the idempotency key is unique: a resubmission returns the first operation.</li>
 * </ul>
 * Faults ({@link CommerceFaults}) are applied after the commit, where they hurt: the refund happened, the caller
 * doesn't know.
 */
@Component
class FakeCommerce implements CommerceClient {

    private static final Logger log = LoggerFactory.getLogger("commerce");

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final CommerceFaults faults;
    private final Clock clock;

    FakeCommerce(JdbcClient jdbc, TransactionTemplate tx, CommerceFaults faults, Clock clock) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.faults = faults;
        this.clock = clock;
    }

    @Override
    public List<Order> recentOrders(String customerId, int limit) {
        return jdbc.sql("select order_id from commerce.orders where customer_id = :c order by placed_at desc limit :n")
                .param("c", customerId).param("n", limit).query(String.class).list().stream()
                .map(id -> order(id).orElseThrow()).toList();
    }

    @Override
    public Optional<Order> order(String orderId) {
        return jdbc.sql("select * from commerce.orders where order_id = :o").param("o", orderId)
                .query((rs, n) -> new Order(rs.getString("order_id"), rs.getString("customer_id"),
                        rs.getString("region"), instant(rs, "placed_at"), instant(rs, "delivered_at"),
                        rs.getString("promo_code"), lines(orderId), carrierEvents(orderId)))
                .optional();
    }

    @Override
    public RefundOperation submitRefund(RefundSubmission s) {
        boolean dedupe = faults.endpoint() == Endpoint.DEDUPE;
        RefundOperation op = tx.execute(status -> {
            if (dedupe && s.idempotencyKey() != null) {
                Optional<RefundOperation> existing = findKey(s.idempotencyKey());
                if (existing.isPresent()) {
                    return existing.get(); // the same request again: the first answer, nothing refunded twice
                }
            }
            int updated = jdbc.sql("""
                            update commerce.order_lines set refunded_usd = refunded_usd + :amt
                            where order_id = :o and item_id = :i and refunded_usd + :amt <= paid_usd""")
                    .param("amt", s.amountUsd()).param("o", s.orderId()).param("i", s.itemId()).update();
            if (updated == 0) {
                throw new IllegalStateException("nothing left to refund on " + s.orderId() + "/" + s.itemId());
            }
            Instant now = clock.instant();
            boolean pending = !faults.pendingFor().isZero();
            String opId = "RF-" + UUID.randomUUID().toString().substring(0, 8);
            try {
                jdbc.sql("""
                                insert into commerce.refunds (operation_id, idempotency_key, order_id, item_id,
                                    amount_usd, status, settles_at, created_at)
                                values (:id, :key, :o, :i, :amt, :status, :settles, :now)""")
                        .param("id", opId).param("key", dedupe ? s.idempotencyKey() : null)
                        .param("o", s.orderId()).param("i", s.itemId()).param("amt", s.amountUsd())
                        .param("status", pending ? "PENDING" : "SUCCEEDED")
                        .param("settles", Timestamp.from(now.plus(faults.pendingFor())))
                        .param("now", Timestamp.from(now)).update();
            } catch (DuplicateKeyException race) {
                // Two submissions with one key at once: the first committed. This one's refund is rolled back with it.
                throw new IllegalStateException("duplicate idempotency key " + s.idempotencyKey(), race);
            }
            return operation(opId).orElseThrow();
        });
        log.info("refund op={} key={} order={} item={} amount={} status={} endpoint={}", op.operationId(),
                s.idempotencyKey(), s.orderId(), s.itemId(), s.amountUsd(), op.status(), faults.endpoint());
        Runnable hook = faults.takeAfterCommit();
        if (hook != null) {
            hook.run();
        }
        if (faults.takeCrash()) {
            log.warn("fault: halting the JVM after commerce committed {}", op.operationId());
            Runtime.getRuntime().halt(137);
        }
        if (faults.takeLoseResponse()) {
            log.warn("fault: losing the response to {} (it committed)", op.operationId());
            throw new CommerceUnavailableException("commerce timed out (operation committed: " + op.operationId() + ")");
        }
        return op;
    }

    @Override
    public Optional<RefundOperation> operation(String operationId) {
        // A PENDING refund settles once its time has come (the fake's stand-in for a payment network).
        jdbc.sql("""
                        update commerce.refunds set status = 'SUCCEEDED'
                        where operation_id = :id and status = 'PENDING' and settles_at <= :now""")
                .param("id", operationId).param("now", Timestamp.from(clock.instant())).update();
        return jdbc.sql("select * from commerce.refunds where operation_id = :id").param("id", operationId)
                .query(FakeCommerce::refund).optional();
    }

    @Override
    public Optional<RefundOperation> findByKey(String idempotencyKey) {
        if (!deduplicates()) {
            throw new UnsupportedOperationException("the legacy refund endpoint can't be asked by idempotency key");
        }
        return findKey(idempotencyKey).flatMap(op -> operation(op.operationId()));
    }

    @Override
    public boolean deduplicates() {
        return faults.endpoint() == Endpoint.DEDUPE;
    }

    private Optional<RefundOperation> findKey(String key) {
        return jdbc.sql("select * from commerce.refunds where idempotency_key = :k").param("k", key)
                .query(FakeCommerce::refund).optional();
    }

    private List<Line> lines(String orderId) {
        return jdbc.sql("select * from commerce.order_lines where order_id = :o order by item_id").param("o", orderId)
                .query((rs, n) -> new Line(rs.getString("item_id"), rs.getString("sku"), rs.getString("name"),
                        rs.getString("category"), rs.getString("listing_description"),
                        rs.getBigDecimal("list_price_usd"), rs.getBigDecimal("paid_usd"),
                        rs.getBigDecimal("refunded_usd")))
                .list();
    }

    private List<CarrierEvent> carrierEvents(String orderId) {
        return jdbc.sql("select * from commerce.carrier_events where order_id = :o order by at").param("o", orderId)
                .query((rs, n) -> new CarrierEvent(instant(rs, "at"), rs.getString("code"), rs.getString("note")))
                .list();
    }

    private static RefundOperation refund(ResultSet rs, int n) throws SQLException {
        return new RefundOperation(rs.getString("operation_id"), rs.getString("idempotency_key"),
                rs.getString("order_id"), rs.getString("item_id"), rs.getBigDecimal("amount_usd"),
                RefundOperation.Status.valueOf(rs.getString("status")), instant(rs, "created_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }
}
