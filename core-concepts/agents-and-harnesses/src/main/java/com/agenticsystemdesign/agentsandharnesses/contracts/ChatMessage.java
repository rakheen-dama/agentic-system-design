package com.agenticsystemdesign.agentsandharnesses.contracts;

import java.util.List;

/**
 * One message of a model request, in the shape all three adapters translate from.
 *
 * @param content    the text (for TOOL, the result or its excerpt)
 * @param toolCalls  ASSISTANT only: the calls it made, else empty
 * @param toolCallId TOOL only: the call this result answers, else null
 */
public record ChatMessage(Role role, String content, List<ToolCall> toolCalls, String toolCallId) {

    public enum Role { SYSTEM, USER, ASSISTANT, TOOL }

    public ChatMessage {
        content = content == null ? "" : content;
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
    }

    public static ChatMessage system(String text) {
        return new ChatMessage(Role.SYSTEM, text, List.of(), null);
    }

    public static ChatMessage user(String text) {
        return new ChatMessage(Role.USER, text, List.of(), null);
    }

    public static ChatMessage assistant(String text, List<ToolCall> calls) {
        return new ChatMessage(Role.ASSISTANT, text, calls, null);
    }

    public static ChatMessage toolResult(String callId, String text) {
        return new ChatMessage(Role.TOOL, text, List.of(), callId);
    }
}
