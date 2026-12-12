package com.agenticsystemdesign.contextengineering.gateway;

import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * Everything one model call needs, in one provider-neutral shape.
 *
 * @param runId           which run pays for this call (budget and step cap are per run)
 * @param purpose         a short label for the call log and the ledger, e.g. "support-turn", "handoff"
 * @param messages        the context, system message first
 * @param tools           the tool definitions offered on this call (each one costs input tokens)
 * @param maxOutputTokens the length limit; reasoning tokens count against it too
 * @param think           whether the model may reason before answering
 * @param responseSchema  a JSON schema the reply must match (constrained decoding), or null for free text
 * @param temperature     null for the model's default; 0 for the checks, so reruns compare like with like
 */
public record ModelRequest(String runId, String purpose, List<Message> messages, List<ToolDefinition> tools,
                           int maxOutputTokens, boolean think, JsonNode responseSchema, Double temperature) {

    public ModelRequest {
        messages = List.copyOf(messages);
        tools = tools == null ? List.of() : List.copyOf(tools);
        if (maxOutputTokens <= 0) {
            throw new IllegalArgumentException("maxOutputTokens must be positive");
        }
    }

    public static ModelRequest of(String runId, String purpose, List<Message> messages) {
        return new ModelRequest(runId, purpose, messages, List.of(), 1024, false, null, null);
    }

    public ModelRequest withTools(List<ToolDefinition> t) {
        return new ModelRequest(runId, purpose, messages, t, maxOutputTokens, think, responseSchema, temperature);
    }

    public ModelRequest withMessages(List<Message> m) {
        return new ModelRequest(runId, purpose, m, tools, maxOutputTokens, think, responseSchema, temperature);
    }

    public ModelRequest withMaxOutputTokens(int max) {
        return new ModelRequest(runId, purpose, messages, tools, max, think, responseSchema, temperature);
    }

    public ModelRequest withThink(boolean t) {
        return new ModelRequest(runId, purpose, messages, tools, maxOutputTokens, t, responseSchema, temperature);
    }

    public ModelRequest withSchema(JsonNode schema) {
        return new ModelRequest(runId, purpose, messages, tools, maxOutputTokens, think, schema, temperature);
    }

    public ModelRequest withTemperature(Double t) {
        return new ModelRequest(runId, purpose, messages, tools, maxOutputTokens, think, responseSchema, t);
    }

    public ModelRequest withPurpose(String p) {
        return new ModelRequest(runId, p, messages, tools, maxOutputTokens, think, responseSchema, temperature);
    }
}
