package com.agenticsystemdesign.multiagentcoordination.gateway;

import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * Everything one model call needs, in the same shape for every provider. Every call of this module is without thinking and
 * without tools: the reply is JSON by a schema, and code does the booking.
 *
 * @param purpose         a short label for the log and the trace, such as "music"
 * @param messages        the context, system message first
 * @param maxOutputTokens the reply's length limit
 * @param responseSchema  a JSON schema the reply has to match (constrained decoding), or null for free text
 */
public record ModelRequest(String purpose, List<Message> messages, int maxOutputTokens, JsonNode responseSchema) {

    public ModelRequest {
        messages = List.copyOf(messages);
        if (maxOutputTokens <= 0) { // Ollama reads 0 as "no limit"
            throw new IllegalArgumentException("maxOutputTokens must be above 0, not " + maxOutputTokens);
        }
    }
}
