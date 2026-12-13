package com.agenticsystemdesign.agentsandharnesses.contracts;

import io.temporal.activity.ActivityInterface;

/** Requester slots, on the {@link TaskQueues#AGENT_RUNS} queue. */
@ActivityInterface(namePrefix = "Admission")
public interface AdmissionActivities {

    /**
     * Takes one of the requester's slots for this run. Throws a retryable failure while all are taken, so the run
     * waits in Temporal's retries (attempts visible in its history). Idempotent per run.
     *
     * @param expiresAtMillis when the slot frees itself even if never released: the run's execution deadline, after
     *                        which Temporal has closed the run whatever happened to it (terminated, reset, timed out)
     */
    void acquireSlot(String requester, String runId, long expiresAtMillis);

    /** Gives the run's slot back. Idempotent; called from a detached scope so a cancelled run releases it too. */
    void releaseSlot(String requester, String runId);
}
