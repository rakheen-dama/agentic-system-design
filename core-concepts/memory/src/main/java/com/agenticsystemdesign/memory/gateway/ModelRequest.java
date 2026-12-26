package com.agenticsystemdesign.memory.gateway;

import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * Everything one model call needs, in the same shape for every provider.
 *
 * @param purpose         a short label for the log and the trace, such as "router"
 * @param messages        the context, system message first
 * @param maxOutputTokens the reply's length limit
 * @param responseSchema  a JSON schema the reply has to match (constrained decoding), or null for free text
 * @param temperature     null for the model's default
 */
public record ModelRequest(String purpose, List<Message> messages, int maxOutputTokens, JsonNode responseSchema,
                           Double temperature) {

    public ModelRequest {
        messages = List.copyOf(messages);
        if (maxOutputTokens <= 0) { // Ollama reads 0 as "no limit"
            throw new IllegalArgumentException("maxOutputTokens must be above 0, not " + maxOutputTokens);
        }
    }

    /** One question at temperature 0, with nothing said before it. */
    public static ModelRequest of(String purpose, String system, String user, int maxOutputTokens, Schema schema) {
        return new ModelRequest(purpose, List.of(Message.system(system), Message.user(user)), maxOutputTokens,
                schema == null ? null : schema.json(), 0.0);
    }
}
