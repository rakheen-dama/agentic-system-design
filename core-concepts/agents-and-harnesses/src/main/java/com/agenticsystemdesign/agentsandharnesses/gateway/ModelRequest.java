package com.agenticsystemdesign.agentsandharnesses.gateway;

import java.util.List;

/**
 * Everything one model call needs, in one provider-neutral shape.
 *
 * @param scope   which task, attempt, worker and agent this call belongs to: the task pays for it (subagent included)
 * @param purpose a label for the call log and the trace, e.g. "turn", "subagent"
 * @param tools   the tool definitions offered on this call; with the system prompt, the stable prefix of every call
 */
public record ModelRequest(RunScope scope, String purpose, List<Message> messages, List<ToolDefinition> tools,
                           int maxOutputTokens, boolean think) {

    public ModelRequest {
        messages = List.copyOf(messages);
        tools = tools == null ? List.of() : List.copyOf(tools);
        if (maxOutputTokens <= 0) {
            throw new IllegalArgumentException("maxOutputTokens must be positive");
        }
    }

    public String runId() {
        return scope.taskId();
    }
}
