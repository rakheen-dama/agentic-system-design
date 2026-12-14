package com.agenticsystemdesign.personalassistant.task;

import com.agenticsystemdesign.personalassistant.gateway.Message;

/** One row of a task's history: a model message, with where it sits and which run wrote it. */
public record StoredMessage(String taskId, int seq, int run, Message message) { }
