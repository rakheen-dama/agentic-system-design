package com.agenticsystemdesign.approvals;

import com.agenticsystemdesign.approvals.metered.MeteredModel;
import com.agenticsystemdesign.approvals.metered.ModelFailure;
import com.agenticsystemdesign.approvals.metered.Run;

/** Answers letters. A refund waits for a person, on a card. */
public interface Approvals {

    /**
     * @param reply   to a letter: the model's draft, or null while a card waits; to a click: what came of it,
     *                as it stands on the card, and null after a yes means that nothing was paid
     * @param card    a question that waits for a person, or null
     * @param order   as it is now
     * @param stopped what failed, or null
     */
    record Outcome(String reply, String card, Order order, String stopped) { }

    Outcome answer(String orderId, String message, MeteredModel model);

    /** @throws Conflict if the card was answered before */
    Outcome decide(Decision said, MeteredModel model);

    /** Our words only: an exception's text can hold SQL, or what a provider wrote. */
    static String why(RuntimeException e) {
        return e instanceof ModelFailure || e instanceof Run.LimitReached ? e.getMessage()
                : "something failed (" + e.getClass().getSimpleName() + ")";
    }
}
