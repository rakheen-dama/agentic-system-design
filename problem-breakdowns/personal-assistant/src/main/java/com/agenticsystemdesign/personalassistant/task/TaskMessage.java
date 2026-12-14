package com.agenticsystemdesign.personalassistant.task;

/**
 * A user message routed to a task. {@code seq} is its seq in the conversation log: the task ignores a seq it has
 * already taken (a delivery retried after a crash).
 */
public record TaskMessage(long seq, String text) { }
