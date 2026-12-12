package com.agenticsystemdesign.agentsandharnesses.task;

/**
 * A worker tried to write for a task it no longer holds: its lease expired and another worker claimed the task
 * (a newer attempt). The write is refused, and the worker stops working on the task.
 */
public class LeaseLostException extends RuntimeException {

    public LeaseLostException(String taskId, int attempt) {
        super("Task %s: attempt %d no longer holds the lease".formatted(taskId, attempt));
    }
}
