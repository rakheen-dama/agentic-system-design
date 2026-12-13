package com.agenticsystemdesign.agentsandharnesses.contracts;

import io.temporal.activity.ActivityInterface;

/** The run record's first and last entries, on the {@link TaskQueues#AGENT_RUNS} queue. */
@ActivityInterface(namePrefix = "Record")
public interface RecordActivities {

    /** Records the task at seq 0 of the run record. Idempotent. */
    void recordTask(TaskRecord task);

    /**
     * Records how the run ended, with its findings, and returns it as saved: with the spend the trace metered for the
     * run and its subagents. Idempotent per run (the first save wins); called from a detached scope.
     */
    RunOutcome saveOutcome(String runId, TaskSpec spec, RunOutcome outcome);
}
