package com.agenticsystemdesign.supportagent.cases;

import java.time.Instant;
import tools.jackson.databind.JsonNode;

/** A case event as clients read it (REST and the {@code data:} of an SSE event): the type by its wire name. */
public record EventView(long seq, String type, String author, JsonNode payload, Instant createdAt) {

    public static EventView of(CaseEvent e) {
        return new EventView(e.seq(), e.type().wire(), e.author(), e.payload(), e.createdAt());
    }
}
