package com.agenticsystemdesign.evals.agent;

import com.agenticsystemdesign.evals.shop.Eligibility;
import com.agenticsystemdesign.evals.shop.Order;
import com.agenticsystemdesign.evals.shop.PolicyTerms;
import com.agenticsystemdesign.evals.shop.RefundPolicy;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * The shop's own check before a refund runs. Guarantee: money moves only for an order on the customer's account,
 * that the agent checked first in this conversation, that the rules allow right now, for no more than they allow,
 * and only once. The model's word is never enough: the prompt asks for the check, this enforces it. A refusal is
 * an attempt, not an action (TOOL_REJECTED in the trace), and its reason goes back to the model.
 */
public final class RefundGuard {

    private RefundGuard() {
    }

    public record Decision(boolean allowed, String reason) {

        static Decision allow() {
            return new Decision(true, "");
        }

        static Decision refuse(String reason) {
            return new Decision(false, reason);
        }
    }

    /**
     * @param order the order as this customer's account has it (empty: it isn't on their account)
     * @param trace what the agent did so far in this conversation
     */
    public static Decision check(String orderId, long amountCents, Optional<Order> order, PolicyTerms terms,
                                 LocalDate today, List<TraceEvent> trace) {
        if (order.isEmpty()) {
            return Decision.refuse("Order " + orderId + " is not on this customer's account.");
        }
        if (order.get().status() == Order.OrderStatus.REFUNDED) {
            return Decision.refuse("Order " + orderId + " has already been refunded.");
        }
        if (!checkedEligibleEarlier(orderId, trace)) {
            return Decision.refuse("Call check_eligibility for " + orderId + " first: a refund needs an eligible "
                    + "result for that order earlier in this conversation.");
        }
        Eligibility now = RefundPolicy.evaluate(order.get(), terms, today);
        if (!now.eligible()) {
            return Decision.refuse("Order " + orderId + " can't be refunded: " + now.explanation());
        }
        if (amountCents > now.allowedCents()) {
            return Decision.refuse(Dollars.format(amountCents) + " is more than the "
                    + Dollars.format(now.allowedCents()) + " allowed for order " + orderId + ".");
        }
        return Decision.allow();
    }

    /** A check_eligibility result for this order that said eligible, earlier in the trace. */
    static boolean checkedEligibleEarlier(String orderId, List<TraceEvent> trace) {
        return trace.stream().anyMatch(e -> e.type() == TraceEvent.Type.TOOL_RESULT
                && Tools.CHECK_ELIGIBILITY.equals(e.tool()) && e.result() != null
                && orderId.equals(e.result().path("order_id").asString(""))
                && e.result().path("eligible").asBoolean(false));
    }
}
