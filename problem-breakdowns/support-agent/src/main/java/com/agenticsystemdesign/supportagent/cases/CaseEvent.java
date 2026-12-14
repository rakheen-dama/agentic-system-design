package com.agenticsystemdesign.supportagent.cases;

import java.time.Instant;
import tools.jackson.databind.JsonNode;

/** One committed event of a case. {@code seq} is the SSE event id. */
public record CaseEvent(String caseId, long seq, EventType type, String author, JsonNode payload,
                        Instant createdAt) { }
