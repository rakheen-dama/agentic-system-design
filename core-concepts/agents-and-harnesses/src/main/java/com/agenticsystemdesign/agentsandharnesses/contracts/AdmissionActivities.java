package com.agenticsystemdesign.agentsandharnesses.contracts;

import io.temporal.activity.ActivityInterface;

/** Requester slots, on the {@link TaskQueues#AGENT_RUNS} queue. */
@ActivityInterface(namePrefix = "Admission")
public interface AdmissionActivities {

    /**
     * Takes one of the requester's slots for this run. Throws a retryable failure while all are taken, so the run
     * waits in Temporal's retries (attempts visible in its history). Idempotent per run.
     */
    void acquireSlot(String requester, String runId);

    /** Gives the run's slot back. Idempotent; called from a detached scope so a cancelled run releases it too. */
    void releaseSlot(String requester, String runId);
}
