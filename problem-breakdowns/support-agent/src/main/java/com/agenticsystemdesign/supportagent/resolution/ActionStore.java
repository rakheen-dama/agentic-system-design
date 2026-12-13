package com.agenticsystemdesign.supportagent.resolution;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The {@code actions} table and its audit trail ({@code action_transitions}).
 *
 * <p>Guarantee: a status changes only from the status its caller read ({@link #move} is a conditional UPDATE on
 * {@code status = :from}), and every change writes a transition row with its actor in the same transaction. The
 * partial unique index {@code one_open_refund_per_item} refuses a second open refund for an item.
 */
@Component
class ActionStore {

    /** A new check, as the Resolution Service decided it. */
    record NewAction(String actionId, String caseId, String customerId, String orderId, String itemId, Reason reason,
                     Decision decision, String detail, BigDecimal amountUsd, String policyId, Integer policyVersion,
                     Risk risk, String riskReasons, String judgeReviewId, Instant expiresAt) { }

    /** The view plus what only the service needs. */
    record Row(ActionView view, Instant sentAt, String exposurePeriod) { }

    private static final String SELECT = """
            select a.*, l.name as item_name
            from actions a left join commerce.order_lines l on l.order_id = a.order_id and l.item_id = a.item_id
            """;

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;

    ActionStore(JdbcClient jdbc, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.tx = tx;
    }

    void insert(NewAction a, ActionStatus status, String actor, Instant now) {
        tx.executeWithoutResult(s -> {
            jdbc.sql("""
                            insert into actions (action_id, case_id, customer_id, order_id, item_id, reason, decision,
                                decision_detail, amount_usd, policy_id, policy_version, risk, risk_reasons, status,
                                judge_review_id, expires_at, created_at, updated_at)
                            values (:id, :case, :c, :o, :i, :reason, :decision, :detail, :amt, :policy, :pv, :risk,
                                    :riskReasons, :status, :review, :expires, :now, :now)""")
                    .param("id", a.actionId()).param("case", a.caseId()).param("c", a.customerId())
                    .param("o", a.orderId()).param("i", a.itemId()).param("reason", a.reason().name())
                    .param("decision", a.decision().name()).param("detail", a.detail()).param("amt", a.amountUsd())
                    .param("policy", a.policyId()).param("pv", a.policyVersion())
                    .param("risk", a.risk() == null ? null : a.risk().name()).param("riskReasons", a.riskReasons())
                    .param("status", status.name()).param("review", a.judgeReviewId())
                    .param("expires", Timestamp.from(a.expiresAt())).param("now", Timestamp.from(now)).update();
            transition(a.actionId(), null, status, actor, a.detail(), now);
        });
    }

    Optional<Row> find(String actionId) {
        return jdbc.sql(SELECT + "where a.action_id = :id").param("id", actionId).query(ActionStore::row).optional();
    }

    Optional<Row> findOnCase(String actionId, String caseId) {
        return jdbc.sql(SELECT + "where a.action_id = :id and a.case_id = :case")
                .param("id", actionId).param("case", caseId).query(ActionStore::row).optional();
    }

    /** Scoped to the case and the customer in the SQL: another case's check id finds nothing. */
    Optional<Row> findScoped(String actionId, String caseId, String customerId) {
        return jdbc.sql(SELECT + "where a.action_id = :id and a.case_id = :case and a.customer_id = :c")
                .param("id", actionId).param("case", caseId).param("c", customerId)
                .query(ActionStore::row).optional();
    }

    List<ActionView> forCase(String caseId) {
        return jdbc.sql(SELECT + "where a.case_id = :case order by a.created_at, a.action_id").param("case", caseId)
                .query(ActionStore::row).list().stream().map(Row::view).toList();
    }

    List<PastCase> pastCases(String customerId, String excludingCaseId, int limit) {
        return jdbc.sql(SELECT + "where a.customer_id = :c and a.case_id <> :x order by a.created_at desc limit :n")
                .param("c", customerId).param("x", excludingCaseId == null ? "" : excludingCaseId)
                .param("n", limit).query((rs, n) -> {
                    ActionView v = row(rs, n).view();
                    return new PastCase(v.caseId(), rs.getTimestamp("created_at").toInstant(), v.orderId(),
                            v.itemId(), v.itemName(), v.status(), v.decision(), v.detail());
                }).list();
    }

    /** Refunds issued or in flight (money moved or may have) for the customer since {@code since}, on any case. */
    int refundsSince(String customerId, Instant since, String excludingActionId) {
        return jdbc.sql("""
                        select count(*) from actions
                        where customer_id = :c and action_id <> :x and created_at >= :since
                          and status in ('SUBMITTING', 'PENDING', 'SUCCEEDED', 'REVIEW')""")
                .param("c", customerId).param("x", excludingActionId == null ? "" : excludingActionId)
                .param("since", Timestamp.from(since)).query(Integer.class).single();
    }

    /** Cards (AWAITING_CONFIRMATION) for this item whose check expired before anyone confirmed them. */
    List<String> staleCards(String orderId, String itemId, Instant now) {
        return jdbc.sql("""
                        select action_id from actions where order_id = :o and item_id = :i
                        and status = 'AWAITING_CONFIRMATION' and expires_at < :now""")
                .param("o", orderId).param("i", itemId).param("now", java.sql.Timestamp.from(now))
                .query(String.class).list();
    }

    /** Serialises this customer's confirmations until the transaction ends: the 30-day count and the ledger agree. */
    void lockCustomer(String customerId) {
        jdbc.sql("select pg_advisory_xact_lock(hashtext(:k))").param("k", "refunds/" + customerId).query().singleRow();
    }

    /**
     * Moves the action from {@code from} to {@code to} and sets {@code columns} (names from this package only), with
     * a transition row. False if the action wasn't in {@code from} (someone else moved it first): nothing changed.
     */
    boolean move(String actionId, ActionStatus from, ActionStatus to, String actor, String note,
                 Map<String, Object> columns, Instant now) {
        return Boolean.TRUE.equals(tx.execute(s -> {
            StringBuilder sql = new StringBuilder("update actions set status = :to, updated_at = :now");
            columns.keySet().forEach(column -> sql.append(", ").append(column).append(" = :").append(column));
            var statement = jdbc.sql(sql + " where action_id = :id and status = :from")
                    .param("to", to.name()).param("now", Timestamp.from(now)).param("id", actionId)
                    .param("from", from.name());
            for (var column : columns.entrySet()) {
                statement = statement.param(column.getKey(), column.getValue() instanceof Enum<?> e ? e.name()
                        : column.getValue());
            }
            if (statement.update() == 0) {
                return false;
            }
            transition(actionId, from, to, actor, note, now);
            return true;
        }));
    }

    /** Records that a submission is about to leave (dedupe endpoint: a retry resends with the same key). */
    void markSent(String actionId, Instant now) {
        jdbc.sql("update actions set sent_at = coalesce(sent_at, :now) where action_id = :id and status = 'SUBMITTING'")
                .param("id", actionId).param("now", Timestamp.from(now)).update();
    }

    /** Legacy endpoint: true only for the first sender. A second caller learns the first may have sent already. */
    boolean markSentOnce(String actionId, Instant now) {
        return jdbc.sql("""
                        update actions set sent_at = :now
                        where action_id = :id and status = 'SUBMITTING' and sent_at is null""")
                .param("id", actionId).param("now", Timestamp.from(now)).update() == 1;
    }

    private void transition(String actionId, ActionStatus from, ActionStatus to, String actor, String note,
                            Instant now) {
        jdbc.sql("""
                        insert into action_transitions (action_id, at, from_status, to_status, actor, note)
                        values (:id, :at, :from, :to, :actor, :note)""")
                .param("id", actionId).param("at", Timestamp.from(now)).param("from", from == null ? null : from.name())
                .param("to", to.name()).param("actor", actor).param("note", note).update();
    }

    private static Row row(ResultSet rs, int n) throws SQLException {
        String detail = rs.getString("status_detail") != null ? rs.getString("status_detail")
                : rs.getString("decision_detail");
        String risk = rs.getString("risk");
        var view = new ActionView(rs.getString("action_id"), rs.getString("case_id"), rs.getString("customer_id"),
                rs.getString("order_id"), rs.getString("item_id"), rs.getString("item_name"),
                Reason.valueOf(rs.getString("reason")), Decision.valueOf(rs.getString("decision")), detail,
                rs.getBigDecimal("amount_usd"), rs.getString("policy_id"),
                rs.getObject("policy_version", Integer.class), risk == null ? null : Risk.valueOf(risk),
                rs.getString("risk_reasons"), ActionStatus.valueOf(rs.getString("status")),
                rs.getString("binding_hash"), rs.getString("operation_id"), rs.getString("judge_review_id"),
                rs.getTimestamp("expires_at").toInstant(), rs.getTimestamp("updated_at").toInstant());
        Timestamp sent = rs.getTimestamp("sent_at");
        return new Row(view, sent == null ? null : sent.toInstant(), rs.getString("exposure_period"));
    }
}
