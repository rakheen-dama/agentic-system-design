package com.agenticsystemdesign.supportagent.support.fakes;

import com.agenticsystemdesign.supportagent.commerce.CommerceClient;
import com.agenticsystemdesign.supportagent.commerce.Order;
import com.agenticsystemdesign.supportagent.commerce.RefundOperation;
import com.agenticsystemdesign.supportagent.commerce.RefundSubmission;
import com.agenticsystemdesign.supportagent.resolution.ActionStatus;
import com.agenticsystemdesign.supportagent.resolution.ActionView;
import com.agenticsystemdesign.supportagent.resolution.CheckRequest;
import com.agenticsystemdesign.supportagent.resolution.Decision;
import com.agenticsystemdesign.supportagent.resolution.PastCase;
import com.agenticsystemdesign.supportagent.resolution.Resolution;
import com.agenticsystemdesign.supportagent.resolution.Risk;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Test-only stand-in until WP-A's Resolution Service is integrated (deleted then). Every check is ELIGIBLE for the
 * line's refundable amount under "damaged-on-arrival v2"; HIGH risk above $100. Actions live in memory; past cases are
 * the world's seeded rows; submission goes to the real (fake) commerce system with the action id as the key, so a test
 * can see whether money moved.
 */
public class FakeResolution implements Resolution {

    private final CommerceClient commerce;
    private final JdbcClient jdbc;
    private final Map<String, ActionView> actions = new LinkedHashMap<>();
    private final AtomicInteger ids = new AtomicInteger();
    private final AtomicInteger checks = new AtomicInteger();

    public FakeResolution(CommerceClient commerce, JdbcClient jdbc) {
        this.commerce = commerce;
        this.jdbc = jdbc;
    }

    /** How many checks were made, by every case: a test's "nothing was checked". */
    public int checks() {
        return checks.get();
    }

    @Override
    public synchronized ActionView checkRefund(CheckRequest r) {
        Order order = commerce.order(r.orderId()).filter(o -> o.customerId().equals(r.customerId()))
                .orElseThrow(() -> new IllegalArgumentException("This customer has no order " + r.orderId() + "."));
        Order.Line line = order.line(r.itemId())
                .orElseThrow(() -> new IllegalArgumentException("Order " + r.orderId() + " has no item " + r.itemId()));
        checks.incrementAndGet();
        BigDecimal amount = line.refundableUsd();
        var view = new ActionView("A-" + ids.incrementAndGet() + "-" + r.caseId(), r.caseId(), r.customerId(),
                r.orderId(), r.itemId(), line.name(), r.reason(), Decision.ELIGIBLE, "eligible (fake)", amount,
                "damaged-on-arrival", 2, amount.compareTo(new BigDecimal("100")) > 0 ? Risk.HIGH : Risk.LOW, null,
                ActionStatus.CHECKED, null, null, null, Instant.now().plus(1, ChronoUnit.DAYS), Instant.now());
        actions.put(view.actionId(), view);
        return view;
    }

    @Override
    public synchronized ActionView requestIssue(String caseId, String customerId, String checkId) {
        ActionView a = actions.get(checkId);
        if (a == null || !a.caseId().equals(caseId) || !a.customerId().equals(customerId)
                || a.status() != ActionStatus.CHECKED) {
            throw new IllegalArgumentException("No refund check " + checkId + " can be issued on this case.");
        }
        return put(a, ActionStatus.AWAITING_CONFIRMATION, "h-" + a.actionId() + "-" + a.amountUsd(), null);
    }

    @Override
    public synchronized ActionView confirm(String caseId, String customerId, String actionId, String bindingHash) {
        ActionView a = mine(caseId, actionId, ActionStatus.AWAITING_CONFIRMATION);
        if (!a.bindingHash().equals(bindingHash)) {
            throw new IllegalArgumentException("The card has changed; please review it again.");
        }
        return put(a, a.risk() == Risk.HIGH ? ActionStatus.AWAITING_REP_APPROVAL : ActionStatus.SUBMITTING,
                a.bindingHash(), null);
    }

    @Override
    public synchronized ActionView decline(String caseId, String customerId, String actionId) {
        return put(mine(caseId, actionId, ActionStatus.AWAITING_CONFIRMATION), ActionStatus.DECLINED, null, null);
    }

    @Override
    public synchronized ActionView repDecide(String caseId, String repId, String actionId, boolean approve,
                                             String note) {
        ActionView a = actions.get(actionId);
        if (a == null || (a.status() != ActionStatus.AWAITING_REP_APPROVAL && a.status() != ActionStatus.SUBMITTING)) {
            throw new IllegalArgumentException("Nothing to decide on " + actionId + ".");
        }
        return put(a, approve ? ActionStatus.SUBMITTING : ActionStatus.REJECTED, a.bindingHash(), null);
    }

    @Override
    public synchronized ActionView submit(String actionId) {
        ActionView a = actions.get(actionId);
        if (a.status() == ActionStatus.SUCCEEDED || a.status() == ActionStatus.PENDING) {
            return a;
        }
        if (a.status() != ActionStatus.SUBMITTING) {
            throw new IllegalStateException(actionId + " is " + a.status() + ", not SUBMITTING");
        }
        RefundOperation op = commerce.submitRefund(new RefundSubmission(actionId, a.orderId(), a.itemId(),
                a.amountUsd()));
        return put(a, ActionStatus.valueOf(op.status().name()), a.bindingHash(), op.operationId());
    }

    @Override
    public synchronized ActionView refresh(String actionId) {
        ActionView a = actions.get(actionId);
        RefundOperation op = commerce.operation(a.operationId()).orElseThrow();
        return put(a, ActionStatus.valueOf(op.status().name()), a.bindingHash(), a.operationId());
    }

    @Override
    public synchronized ActionView view(String actionId) {
        ActionView a = actions.get(actionId);
        if (a == null) {
            throw new IllegalArgumentException("No action " + actionId + ".");
        }
        return a;
    }

    @Override
    public synchronized List<ActionView> forCase(String caseId) {
        return actions.values().stream().filter(a -> a.caseId().equals(caseId)).toList();
    }

    @Override
    public List<PastCase> pastCases(String customerId, String excludingCaseId, int limit) {
        return jdbc.sql("""
                        select a.case_id, a.created_at, a.order_id, a.item_id, l.name, a.status, a.decision,
                               a.decision_detail
                        from actions a left join commerce.order_lines l on l.order_id = a.order_id
                                                                       and l.item_id = a.item_id
                        where a.customer_id = :c and a.case_id <> :case
                        order by a.created_at desc limit :n""")
                .param("c", customerId).param("case", excludingCaseId).param("n", limit)
                .query((rs, n) -> new PastCase(rs.getString("case_id"), rs.getTimestamp("created_at").toInstant(),
                        rs.getString("order_id"), rs.getString("item_id"), rs.getString("name"),
                        ActionStatus.valueOf(rs.getString("status")), Decision.valueOf(rs.getString("decision")),
                        rs.getString("decision_detail")))
                .list();
    }

    private ActionView mine(String caseId, String actionId, ActionStatus expected) {
        ActionView a = actions.get(actionId);
        if (a == null || !a.caseId().equals(caseId) || a.status() != expected) {
            throw new IllegalArgumentException("Action " + actionId + " is not awaiting confirmation on this case.");
        }
        return a;
    }

    private ActionView put(ActionView a, ActionStatus status, String hash, String operationId) {
        var next = new ActionView(a.actionId(), a.caseId(), a.customerId(), a.orderId(), a.itemId(), a.itemName(),
                a.reason(), a.decision(), a.detail(), a.amountUsd(), a.policyId(), a.policyVersion(), a.risk(),
                a.riskReasons(), status, hash, operationId, a.judgeReviewId(), a.expiresAt(), Instant.now());
        actions.put(a.actionId(), next);
        return next;
    }
}
