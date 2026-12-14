package com.agenticsystemdesign.personalassistant.conversation;

import java.time.Instant;
import tools.jackson.databind.JsonNode;

/** One committed entry of a user's conversation log. {@code seq} is the SSE event id. */
public record Event(long seq, EventType type, String taskId, JsonNode payload, Instant createdAt) { }
