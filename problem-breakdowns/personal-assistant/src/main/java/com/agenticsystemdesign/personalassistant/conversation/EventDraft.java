package com.agenticsystemdesign.personalassistant.conversation;

import tools.jackson.databind.JsonNode;

/**
 * An event to append. {@code dedupeKey} names the write (e.g. "assistant:task-7:run-2"), so a retried activity
 * appends nothing twice: the log returns the event the first attempt wrote.
 */
public record EventDraft(EventType type, String taskId, String dedupeKey, JsonNode payload) {

    public EventDraft {
        if (dedupeKey == null || dedupeKey.isBlank()) {
            throw new IllegalArgumentException("every event has a dedupe key");
        }
    }
}
