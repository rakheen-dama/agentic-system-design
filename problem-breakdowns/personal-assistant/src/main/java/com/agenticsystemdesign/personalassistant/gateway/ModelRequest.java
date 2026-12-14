package com.agenticsystemdesign.personalassistant.gateway;

import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * Everything one model call needs, in one provider-neutral shape.
 *
 * @param budgetKey       who pays: a task ({@code task-<id>}), a user's day of routing and memory calls, or a
 *                        benchmark run; the gateway reserves against its budget row
 * @param userId          for the trace
 * @param taskId          for the trace, or null (router and memory calls)
 * @param step            the model call within its task run (or a counter for other purposes); with the purpose and
 *                        task it names the call, so a retried activity reuses its reservation
 * @param purpose         agent | router | memory
 * @param messages        the context, system message first
 * @param tools           the tool definitions offered on this call
 * @param maxOutputTokens the length limit; reasoning tokens count against it too
 * @param think           whether the model may reason before answering
 * @param responseSchema  a JSON schema the reply must match (constrained decoding), or null for free text
 * @param temperature     null for the model's default
 */
public record ModelRequest(String budgetKey, String userId, String taskId, String step, String purpose,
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

    /** Names this call for its budget reservation: the same call retried reuses it. */
    public String callKey() {
        return purpose + "/" + userId + "/" + taskId + "/" + step;
    }
}
