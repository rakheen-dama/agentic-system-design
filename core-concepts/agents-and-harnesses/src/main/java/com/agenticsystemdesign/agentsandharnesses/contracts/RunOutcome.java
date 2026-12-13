package com.agenticsystemdesign.agentsandharnesses.contracts;

/**
 * How a run ended. {@link Status#DONE} only ever follows a VERIFIED snapshot that was approved and published.
 *
 * @param spendUsd    model spend as metered: the run's and its subagents' rows in the trace (failed tries at the worst
 *                    case the gateway charged). This is the spend reports show
 * @param reservedUsd what the budget cap counted: the metered spend, plus all a call that never came back (a dead
 *                    worker, a cancelled call) could have spent. Shown beside {@code spendUsd} where the two
 *                    differ
 * @param turns       model turns taken by the main loop
 */
public record RunOutcome(Status status, String summary, Findings findings, double spendUsd, double reservedUsd,
                         int turns) {

    /** This outcome with the spend the trace metered. */
    public RunOutcome withSpend(double meteredUsd) {
        return new RunOutcome(status, summary, findings, meteredUsd, reservedUsd, turns);
    }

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
