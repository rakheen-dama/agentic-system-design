package com.agenticsystemdesign.approvals;

import com.agenticsystemdesign.approvals.metered.MeteredModel;
import com.agenticsystemdesign.approvals.metered.ModelFailure;
import com.agenticsystemdesign.approvals.metered.Run;

/** Answers letters. A refund waits for a person, on a card. */
public interface Approvals {

    /**
     * @param draft   the model's words, unchecked, or null
     * @param result  what came of a click, as it stands on the card; null after a yes: nothing was paid
     * @param card    a question that waits for a person, or null
     * @param order   as it is now
     * @param stopped what failed, or null
     */
    record Outcome(String draft, String result, String card, Order order, String stopped) {

        /** Stands above every draft, which may claim a refund. A letter can only ask for one. */
        public String money() {
            return "This letter moved no money. "
                    + (card == null && stopped == null ? "No refund was asked for. " : "")
                    + "Refunded so far: £" + order.refunded() + ".";
        }
    }

    Outcome answer(String orderId, String message, MeteredModel model);

    /** @throws Conflict if the card was answered before */
    Outcome decide(Decision said, MeteredModel model);

    /** Our words only: an exception's text can hold SQL, or what a provider wrote. */
    static String why(RuntimeException e) {
        return e instanceof ModelFailure || e instanceof Run.LimitReached ? e.getMessage()
                : "something failed (" + e.getClass().getSimpleName() + ")";
    }
}
