package com.agenticsystemdesign.evals.review;

import com.agenticsystemdesign.evals.agent.TraceEvent;
import com.agenticsystemdesign.evals.evalset.Category;
import com.agenticsystemdesign.evals.evalset.EvalCase;
import com.agenticsystemdesign.evals.evalset.Expected;
import com.agenticsystemdesign.evals.evalset.Fixture;
import com.agenticsystemdesign.evals.grade.TracePredicates;
import com.agenticsystemdesign.evals.online.Conversation;
import java.util.List;
import java.util.Objects;

/**
 * Turns a confirmed production failure into an eval case that reproduces it. Guarantee: the case runs in the world
 * the agent saw, not the shop as it is now: the conversation's date, its snapshot of the customer's orders, and a
 * payment provider that declines the orders whose refund was declined in that conversation (a fixture world can't
 * know the card was closed, but the trace shows the provider's answer). The expected outcome is the reviewer's;
 * nothing here guesses it.
 */
public final class FixtureFromConversation {

    private FixtureFromConversation() {
    }

    /** {@code prod-<first 8 characters of the conversation id>}. */
    public static String caseId(String conversationId) {
        return "prod-" + conversationId.substring(0, Math.min(8, conversationId.length()));
    }

    public static Fixture fixture(Conversation c) {
        return new Fixture(c.snapshot().asOf(), c.snapshot().orders(), declinedOrders(c.trace()));
    }

    /**
     * @param category null: FAILURE_INJECTED when the provider declined something (the world failed), else TRICKY
     */
    public static EvalCase evalCase(Conversation c, Expected expected, Category category) {
        Objects.requireNonNull(expected, "a case needs the reviewer's expected outcome");
        Fixture fixture = fixture(c);
        Category kind = category != null ? category
                : fixture.declineOrderIds().isEmpty() ? Category.TRICKY : Category.FAILURE_INJECTED;
        return new EvalCase(caseId(c.conversationId()), kind, c.customerId(), c.message(), fixture, expected);
    }

    /** Orders whose {@code issue_refund} came back DECLINED from the provider in this trace, in order, once each. */
    static List<String> declinedOrders(List<TraceEvent> trace) {
        return trace.stream()
                .filter(e -> e.type() == TraceEvent.Type.TOOL_RESULT && TracePredicates.ISSUE_REFUND.equals(e.tool()))
                .filter(e -> e.result() != null && "DECLINED".equals(e.result().path("status").asString("")))
                .map(e -> e.result().path("order_id").asString(e.orderId()))
                .distinct().toList();
    }
}
