package com.agenticsystemdesign.personalassistant.memory;

import io.temporal.activity.ActivityInterface;
import java.util.List;

/**
 * The memory workflow's activities, built per cell ({@link MemoryComponent}): they hold that user's database only.
 * Both are safe to retry: a job finds its {@code memory_jobs} row, a forget finds nothing left to remove.
 */
@ActivityInterface(namePrefix = "Memory")
public interface MemoryActivities {

    /** What one memory job wrote and what it refused, each with its reason (also kept in {@code memory_jobs}). */
    record JobResult(List<String> applied, List<String> refused) { }

    /** The memory job of one finished task run (component 10). */
    JobResult review(String taskId, int run);

    /** Forgets what matches {@code what} (component 12). */
    MemoryWorkflow.ForgetResult forget(String what);
}
