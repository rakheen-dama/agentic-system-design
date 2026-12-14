package com.agenticsystemdesign.supportagent.resolution;

import java.util.Set;

/**
 * An action's lifecycle. A check starts CHECKED (or INELIGIBLE); issue_refund moves an ELIGIBLE check to
 * AWAITING_CONFIRMATION; the customer's confirmation moves it to SUBMITTING, or to AWAITING_REP_APPROVAL when the risk
 * is HIGH or the monthly exposure is spent; then PENDING / SUCCEEDED / FAILED, or REVIEW when the outcome can't be
 * known safely.
 */
public enum ActionStatus {
    CHECKED, INELIGIBLE, EXPIRED,
    AWAITING_CONFIRMATION, DECLINED,
    AWAITING_REP_APPROVAL, REJECTED,
    SUBMITTING, PENDING, SUCCEEDED, FAILED, REVIEW;

    /**
     * Statuses in which money may still move, or may have moved without our knowing (REVIEW): at most one per item
     * (a partial unique index), so no second refund opens for the item until a person has looked at commerce.
     */
    public static final Set<ActionStatus> OPEN = Set.of(AWAITING_CONFIRMATION, AWAITING_REP_APPROVAL, SUBMITTING,
            PENDING, REVIEW);

    public boolean isFinal() {
        return this == INELIGIBLE || this == EXPIRED || this == DECLINED || this == REJECTED || this == SUCCEEDED
                || this == FAILED || this == REVIEW;
    }
}
