package com.agenticsystemdesign.approvals;

import com.agenticsystemdesign.approvals.metered.MeteredModel;

/** Answers letters. A refund that a person has to decide becomes a card. */
public interface Approvals {

    /**
     * @param reply   null while the letter waits for a person, or if the model failed
     * @param card    the question to a person, or null
     * @param order   as it is now: the model's words can be missing or wrong, this can't
     * @param stopped why there is no reply, or null
     */
    record Outcome(String letter, String reply, String card, Order order, String stopped) { }

    Outcome answer(String orderId, String message, MeteredModel model);

    /** @throws Conflict if the click doesn't count */
    Outcome decide(Decision decision, MeteredModel model);
}
