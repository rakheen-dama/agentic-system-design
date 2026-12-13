package com.agenticsystemdesign.evals.gateway;

import java.util.List;

/**
 * One entry in the context. Chat APIs give us roles; on the GPU it all becomes one token sequence with role
 * markers between the parts (the lesson's "what goes into context").
 *
 * @param toolCalls  on an ASSISTANT message: the tools the model asked for (they end its turn)
 * @param toolCallId on a TOOL message: which call this is the result of
 * @param section    where this entry came from (system, preload, history, tool-result, case-update, ...). Never
 *                   sent to the model: the trace uses it to say how many tokens each part of the context took.
 */
public record Message(Role role, String content, List<ToolCall> toolCalls, String toolCallId, String toolName,
                      String section) {

    public enum Role { SYSTEM, USER, ASSISTANT, TOOL }

    public Message {
        content = content == null ? "" : content;
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
        section = section == null ? role.name().toLowerCase(java.util.Locale.ROOT) : section;
    }

    public static Message system(String content) {
        return new Message(Role.SYSTEM, content, null, null, null, "system");
    }

    public static Message user(String content) {
        return new Message(Role.USER, content, null, null, null, "user");
    }

    public static Message assistant(String content) {
        return new Message(Role.ASSISTANT, content, null, null, null, "reply");
    }

    public static Message assistant(String content, List<ToolCall> calls) {
        return new Message(Role.ASSISTANT, content, calls, null, null, calls.isEmpty() ? "reply" : "tool-call");
    }

    public static Message toolResult(ToolCall call, String content) {
        return new Message(Role.TOOL, content, null, call.id(), call.name(), "tool-result");
    }

    public Message withSection(String s) {
        return new Message(role, content, toolCalls, toolCallId, toolName, s);
    }

    public Message withContent(String c) {
        return new Message(role, c, toolCalls, toolCallId, toolName, section);
    }

    public boolean hasToolCalls() {
        return !toolCalls.isEmpty();
    }
}
