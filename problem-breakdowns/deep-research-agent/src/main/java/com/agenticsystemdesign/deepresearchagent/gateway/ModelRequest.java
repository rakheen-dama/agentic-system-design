package com.agenticsystemdesign.deepresearchagent.gateway;

import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * Everything one model call needs, in the same shape for every provider. Every call of this module is without thinking,
 * unless the model can't do without, and at temperature 0 where the provider takes one.
 *
 * @param purpose         a short label for the log and the trace, such as "reader"
 * @param messages        the context, system message first
 * @param tools           the tools the model may ask for on this call; each definition costs input tokens
 * @param maxOutputTokens the reply's length limit; what a model thinks isn't in it
 * @param responseSchema  a JSON schema the reply has to match (constrained decoding), or null for free text
 */
public record ModelRequest(String purpose, List<Message> messages, List<ToolDefinition> tools, int maxOutputTokens,
                           JsonNode responseSchema) {

    /** A call without tools. */
    public ModelRequest(String purpose, List<Message> messages, int maxOutputTokens, JsonNode responseSchema) {
        this(purpose, messages, List.of(), maxOutputTokens, responseSchema);
    }

    public ModelRequest {
        messages = List.copyOf(messages);
        tools = List.copyOf(tools);
        if (maxOutputTokens <= 0) { // Ollama reads 0 as "no limit"
            throw new IllegalArgumentException("maxOutputTokens must be above 0, not " + maxOutputTokens);
        }
    }
}
