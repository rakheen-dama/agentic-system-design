package com.agenticsystemdesign.incidentinvestigationagent.gateway;

import java.util.List;

/**
 * One entry in the context, in the shape every adapter translates from.
 *
 * @param toolCalls  on an ASSISTANT message: the tools the model asked for (they end its turn)
 * @param toolCallId on a TOOL message: which call this is the result of
 * @param toolName   on a TOOL message: the tool's name (Ollama wants it)
 */
public record Message(Kind kind, String content, List<ToolCall> toolCalls, String toolCallId, String toolName) {

    public enum Kind { SYSTEM, USER, ASSISTANT, TOOL }

    public Message {
        content = content == null ? "" : content;
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
    }

    public static Message system(String content) {
        return new Message(Kind.SYSTEM, content, null, null, null);
    }

    public static Message user(String content) {
        return new Message(Kind.USER, content, null, null, null);
    }

    public static Message assistant(String content) {
        return new Message(Kind.ASSISTANT, content, null, null, null);
    }

    public static Message assistant(String content, List<ToolCall> calls) {
        return new Message(Kind.ASSISTANT, content, calls, null, null);
    }

    public static Message toolResult(String callId, String toolName, String content) {
        return new Message(Kind.TOOL, content, null, callId, toolName);
    }

    public boolean hasToolCalls() {
        return !toolCalls.isEmpty();
    }
}
