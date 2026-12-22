package com.agenticsystemdesign.exceptionhandlingrecovery.gateway;

import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * Everything one model call needs, in the same shape for every provider.
 *
 * @param purpose         a short label for the log and the trace, such as "router"
 * @param messages        the context, system message first
 * @param tools           the tools the model may ask for on this call; each definition costs input tokens
 * @param maxOutputTokens the reply's length limit; reasoning counts against it too
 * @param think           whether the model may reason before it answers
 * @param responseSchema  a JSON schema the reply has to match (constrained decoding), or null for free text
 * @param temperature     null for the model's default
 */
public record ModelRequest(String purpose, List<Message> messages, List<ToolDefinition> tools, int maxOutputTokens,
                           boolean think, JsonNode responseSchema, Double temperature) {

    public ModelRequest {
        messages = List.copyOf(messages);
        tools = tools == null ? List.of() : List.copyOf(tools);
        if (maxOutputTokens <= 0) { // Ollama reads 0 as "no limit"
            throw new IllegalArgumentException("maxOutputTokens must be above 0, not " + maxOutputTokens);
        }
    }
}
