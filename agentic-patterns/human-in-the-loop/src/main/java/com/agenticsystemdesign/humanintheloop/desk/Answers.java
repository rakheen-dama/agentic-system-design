package com.agenticsystemdesign.humanintheloop.desk;

import com.agenticsystemdesign.humanintheloop.action.ActionType;
import com.agenticsystemdesign.humanintheloop.action.TheatreActions;
import com.agenticsystemdesign.humanintheloop.card.Decision;
import com.agenticsystemdesign.humanintheloop.card.Proposal;

/** What the agent is told, written by code. Each answer starts with what happened: DONE, CHANGED, NOT DONE or ERROR. */
final class Answers {

    static final String ASKED_TOO_OFTEN = "NOT DONE: you have asked three times.";
    static final String KEPT_CHANGING = "NOT DONE: the order kept changing while this was decided. "
            + "Tell the customer that a colleague will look at it and write to them.";
    static final String NO_REPLY = "A colleague will write to you.";

    private Answers() { }

    /** @param first what the agent asked for; "changed" means that something else ran, not that versions were made */
    static String done(Proposal first, Proposal ran, Decision decision, String result) {
        ActionType action = TheatreActions.find(ran.action()).orElseThrow();
        String happened = first.params().equals(ran.params()) ? "DONE: " + result + "."
                : "CHANGED by staff: " + result + ", " + action.instead().apply(first.params()) + ".";
        return happened + staffSay(decision.reason() != null ? decision.reason() : ran.reason());
    }

    static String notDone(Decision decision) {
        return switch (decision.kind()) {
            case REJECT -> "NOT DONE: staff said no." + staffSay(decision.reason());
            case EXPIRE -> "NOT DONE: nobody at the box office decided in time, and that counts as no. "
                    + "Tell the customer that a colleague will look at it and write to them.";
            case FORBID -> "NOT DONE: this isn't allowed: " + decision.reason() + ".";
            case APPROVE, EDIT -> throw new IllegalStateException(decision.kind() + " isn't a no");
        };
    }

    static String error(String sentence) {
        return "ERROR: " + sentence + ".";
    }

    private static String staffSay(String reason) {
        return reason == null ? "" : " Staff say: \"" + reason + "\"";
    }
}
