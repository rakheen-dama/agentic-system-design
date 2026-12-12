package com.agenticsystemdesign.agentsandharnesses.gateway;

import java.time.Instant;

/**
 * Where a task's spend is kept: durably, and visible to every worker. Before a call is sent, its worst-case cost is
 * written down as a reservation; the reservation is then settled to the real cost, or released if the call failed
 * before anything was billed. A worker that takes over a task (its predecessor's call may still be running) sees
 * the predecessor's reservation, and a settlement that never happens (the process died, the database blipped) leaves
 * the worst case counted: the cap errs towards spending less, never more. Found by review: the first version kept
 * reservations in one JVM's memory.
 */
public interface SpendLedger {

    /**
     * Atomically: checks this attempt still holds the task, that spend so far + calls in flight + this call's worst
     * case fit the cap, and records the reservation.
     *
     * @return the reservation's id
     * @throws BudgetExceededException when the call could take the task past its cap
     */
    long reserve(ModelRequest request, double worstCaseUsd);

    /** The call came back: replace the reservation with what it really used. */
    void settle(long reservation, ModelRequest request, ModelResponse response, Instant startedAt,
                int estimatedInputTokens);

    /** The call failed: charge {@code chargeUsd} (zero if the provider refused it, the worst case if it may be billed). */
    void release(long reservation, double chargeUsd, String why);
}
