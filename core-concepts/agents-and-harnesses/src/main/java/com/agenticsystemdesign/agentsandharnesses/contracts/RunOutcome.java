package com.agenticsystemdesign.agentsandharnesses.contracts;

/**
 * How a run ended. {@link Status#DONE} only ever follows a VERIFIED snapshot that was approved and published.
 *
 * @param spendUsd model spend, subagents and failed attempts included
 * @param turns    model turns taken by the main loop
 */
public record RunOutcome(Status status, String summary, Findings findings, double spendUsd, int turns) {

    public enum Status {
        /** Verified, approved, published (or, for a run that may not propose, the investigation finished). */
        DONE,
        NOT_FIXED,
        UNVERIFIED,
        /** Turn cap, hard deadline, repeats or the repair limit. */
        INCOMPLETE,
        BUDGET,
        REJECTED,
        APPROVAL_EXPIRED,
        CANCELLED
    }
}
