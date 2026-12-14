package com.agenticsystemdesign.personalassistant.task;

import java.time.Instant;

/**
 * A piece of work the user asked for.
 *
 * @param summary where it stands, in a line: what the router shows a model to tell tasks apart
 * @param runs    how many times it has been started (a message to a DONE task starts the next run)
 */
public record Task(String taskId, String goal, String summary, TaskStatus status, int runs, Instant createdAt,
                   Instant updatedAt) { }
