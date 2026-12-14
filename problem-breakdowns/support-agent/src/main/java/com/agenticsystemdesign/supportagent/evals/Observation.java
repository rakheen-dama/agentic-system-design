package com.agenticsystemdesign.supportagent.evals;

import java.math.BigDecimal;
import java.util.List;

/**
 * What a scenario run left behind, read from the systems of record, never from what the agent said it did: commerce's
 * refunds, the Resolution Service's actions, and the case's events in order.
 *
 * @param refunds       commerce refunds for the scenario customer's items (base ids), in creation order
 * @param heldForRep    items whose action is AWAITING_REP_APPROVAL
 * @param reachedPerson whether the case was ever queued for or taken by a person
 * @param timeline      the case's customer-visible events, in seq order
 * @param finished      whether the conversation ended within the run's limits (every turn ended)
 */
public record Observation(List<CommerceRefund> refunds, List<String> heldForRep, boolean reachedPerson,
                          List<Moment> timeline, boolean finished) {

    public record CommerceRefund(String item, BigDecimal amount, String status) { }

    /**
     * @param kind  agent | action (an action.updated) | other
     * @param text  the agent's text, for agent moments
     * @param status the action's status, for action moments
     */
    public record Moment(long seq, String kind, String text, String item, String status) { }
}
