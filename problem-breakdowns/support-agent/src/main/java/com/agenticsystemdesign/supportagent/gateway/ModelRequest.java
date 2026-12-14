package com.agenticsystemdesign.supportagent.gateway;

import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * Everything one model call needs, in one provider-neutral shape.
 *
 * @param budgetKey       who pays: the case id; the gateway reserves against its budget row (a suite's cap is the sum
 *                        of its cases', checked by the suite runner)
 * @param caseId          for the trace, or null
 * @param turn            the case's AI turn, for the trace (0 if none)
 * @param step            the model call within the turn, for the trace
 * @param purpose         agent | router | judge | compaction
 * @param route           CHEAP | STRONG for agent calls, else null
 * @param messages        the context, system message first
 * @param tools           the tool definitions offered on this call
 * @param maxOutputTokens the length limit; reasoning tokens count against it too
 * @param think           whether the model may reason before answering
 * @param responseSchema  a JSON schema the reply must match (constrained decoding), or null for free text
 * @param temperature     null for the model's default
 */
public record ModelRequest(String budgetKey, String caseId, int turn, int step, String purpose, String route,
                           List<Message> messages, List<ToolDefinition> tools, int maxOutputTokens, boolean think,
                           JsonNode responseSchema, Double temperature) {

    public ModelRequest {
        messages = List.copyOf(messages);
        tools = tools == null ? List.of() : List.copyOf(tools);
        if (maxOutputTokens <= 0) {
            throw new IllegalArgumentException("maxOutputTokens must be positive");
        }
        if (budgetKey == null || budgetKey.isBlank()) {
            throw new IllegalArgumentException("every model call has a budget key");
        }
    }
}
