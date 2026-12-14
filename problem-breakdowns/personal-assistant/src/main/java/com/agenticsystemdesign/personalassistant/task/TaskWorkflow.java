package com.agenticsystemdesign.personalassistant.task;

import io.temporal.workflow.QueryMethod;
import io.temporal.workflow.SignalMethod;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;

/**
 * A task ({@code task-<taskId>}) on the user's cell queue: the agent loop. Reached only by signal-with-start from the
 * conversation's routing step, so a message for a DONE task starts its next run.
 */
@WorkflowInterface
public interface TaskWorkflow {

    static String id(String taskId) {
        return "task-" + taskId;
    }

    @WorkflowMethod
    void run(String taskId);

    /** A message routed to this task: applied before the loop's next model call (and before pending tools run). */
    @SignalMethod
    void userMessage(TaskMessage message);

    /** The broker settled a decision on one of this task's actions. No authority: the task re-reads the broker. */
    @SignalMethod
    void actionDecided(String actionId);

    @QueryMethod
    Control control();

    /** What the task is doing, for the client and the tests. */
    record Control(String status, int step, String waitingOnAction) { }
}
