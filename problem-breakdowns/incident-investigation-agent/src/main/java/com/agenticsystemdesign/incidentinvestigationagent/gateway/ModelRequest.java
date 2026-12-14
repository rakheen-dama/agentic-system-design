package com.agenticsystemdesign.incidentinvestigationagent.gateway;

import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * Everything one model call needs, in one provider-neutral shape. Who calls (role, investigation, author) is passed
 * beside it to {@link ModelGateway#call}.
 *
 * @param callKey         names this call within its investigation, the same on every attempt (e.g.
 *                        {@code lead/step-7}): a retried activity reuses it, so the dead attempt's reservation is
 *                        found and charged. Required: a random key would leave that reservation held forever
 * @param messages        the context, system message first
 * @param tools           the tool definitions offered on this call
 * @param maxOutputTokens the length limit; reasoning tokens count against it too
 * @param think           whether the model may reason first; null: the role's setting in the profile
 * @param responseSchema  a JSON schema the reply must match (constrained decoding), or null for free text
 */
public record ModelRequest(String callKey, List<Message> messages, List<ToolDefinition> tools, int maxOutputTokens,
                           Boolean think, JsonNode responseSchema) {

    public ModelRequest {
        messages = List.copyOf(messages);
        tools = tools == null ? List.of() : List.copyOf(tools);
        if (callKey == null || callKey.isBlank()) {
            throw new IllegalArgumentException("every model call needs a deterministic callKey");
        }
        if (maxOutputTokens <= 0) {
            throw new IllegalArgumentException("maxOutputTokens must be positive");
        }
    }

    public static ModelRequest of(String callKey, List<Message> messages, List<ToolDefinition> tools,
                                  int maxOutputTokens) {
        return new ModelRequest(callKey, messages, tools, maxOutputTokens, null, null);
    }
}
