package com.agenticsystemdesign.approvals;

import com.agenticsystemdesign.approvals.metered.MeteredModel;
import com.agenticsystemdesign.approvals.metered.ModelFailure;
import com.agenticsystemdesign.approvals.metered.Run;
import org.slf4j.LoggerFactory;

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
            String noCard = stopped == null ? "No refund was asked for. "
                    : "Something failed, so nobody will be asked. ";
            return "This letter moved no money. " + (card == null ? noCard : "")
                    + "Refunded so far: £" + order.refunded() + ".";
        }
    }

    Outcome answer(String orderId, String message, MeteredModel model);

    /** @throws Conflict if the card was answered before */
    Outcome decide(Decision said, MeteredModel model);

    /** What failed, for the answer and as a line in the log. @param what the letter or the card */
    static String stopped(String what, Exception e) {
        String why = why(e);
        LoggerFactory.getLogger(Approvals.class).error("{} stopped: {}", what, why);
        return why;
    }

    /** Our words only: an exception's text can hold SQL, or what a provider wrote. */
    static String why(Exception e) {
        return e instanceof ModelFailure || e instanceof Run.LimitReached ? e.getMessage()
                : "something failed (" + e.getClass().getSimpleName() + ")";
    }
}
