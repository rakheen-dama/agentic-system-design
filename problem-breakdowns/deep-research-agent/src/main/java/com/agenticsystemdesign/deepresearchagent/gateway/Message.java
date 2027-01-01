package com.agenticsystemdesign.deepresearchagent.gateway;

import java.util.List;

/**
 * One entry in the context the model reads.
 *
 * @param toolCalls  on an ASSISTANT message: the tools the model asked for (they end its turn)
 * @param toolCallId on a TOOL message: which call this is the result of
 * @param asItCame   on an ASSISTANT message: the turn in its provider's own form, or null. Only that provider's adapter reads it
 */
public record Message(Role role, String content, List<ToolCall> toolCalls, String toolCallId, String toolName,
                      AsItCame asItCame) {

    public enum Role { SYSTEM, USER, ASSISTANT, TOOL }

    /** A turn with something in it that our own form doesn't have, such as signed thinking. */
    public interface AsItCame { }

    public Message {
        content = content == null ? "" : content;
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
    }

    public static Message system(String content) {
        return new Message(Role.SYSTEM, content, null, null, null, null);
    }

    public static Message user(String content) {
        return new Message(Role.USER, content, null, null, null, null);
    }

    public static Message assistant(String content) {
        return new Message(Role.ASSISTANT, content, null, null, null, null);
    }

    public static Message assistant(String content, List<ToolCall> calls) {
        return new Message(Role.ASSISTANT, content, calls, null, null, null);
    }

    public static Message toolResult(ToolCall call, String content) {
        return new Message(Role.TOOL, content, null, call.id(), call.name(), null);
    }

    public boolean hasToolCalls() {
        return !toolCalls.isEmpty();
    }
}
