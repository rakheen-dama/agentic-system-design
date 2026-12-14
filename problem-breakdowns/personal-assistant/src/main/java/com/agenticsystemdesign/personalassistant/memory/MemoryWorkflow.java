package com.agenticsystemdesign.personalassistant.memory;

import io.temporal.workflow.SignalMethod;
import io.temporal.workflow.UpdateMethod;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;

/**
 * One per user ({@code memory-<user>}), on the user's cell queue: the single writer of the user's memory (WP-C).
 * Memory jobs and forgets run one at a time, in arrival order, so a job can't write a fact a forget just removed.
 * Reached by signal-with-start (a finished task run) and update-with-start (a forget).
 */
@WorkflowInterface
public interface MemoryWorkflow {

    static String id(String userId) {
        return "memory-" + userId;
    }

    @WorkflowMethod
    void run();

    /** A task run finished: review it and update the user's memory (once per task run). */
    @SignalMethod
    void taskFinished(String taskId, int run);

    /** Forgets what matches {@code what} in the profile and notes, and keeps it from being learned again. */
    @UpdateMethod
    ForgetResult forget(String what);

    /** @param removed short descriptions of what was removed ("profile: home_city", "note: Lisbon trip") */
    record ForgetResult(java.util.List<String> removed) { }
}
