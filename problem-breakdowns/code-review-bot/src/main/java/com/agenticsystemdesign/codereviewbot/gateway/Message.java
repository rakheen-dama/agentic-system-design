package com.agenticsystemdesign.codereviewbot.gateway;

import java.util.List;

/**
 * One entry in the context, in the shape every adapter translates from.
 *
 * @param replay     on an ASSISTANT message: the turn as its provider needs it back, or null; see {@link Replay}
 * @param toolCalls  on an ASSISTANT message: the tools the model asked for (they end its turn)
 * @param toolCallId on a TOOL message: which call this is the result of
 * @param toolName   on a TOOL message: the tool's name (Ollama wants it)
 */
public record Message(Kind kind, String content, List<ToolCall> toolCalls, String toolCallId, String toolName,
                      Replay replay) {

    /**
     * A provider's own form of an assistant turn, kept unread and sent back unchanged. Claude signs its thinking and
     * wants it back, exactly as it was, while a tool loop goes on.
     *
     * @param tokens what the hidden part (thinking) adds to the next prompt
     */
    public record Replay(String provider, String content, int tokens) { }

    public enum Kind { SYSTEM, USER, ASSISTANT, TOOL }

    public Message {
        content = content == null ? "" : content;
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
    }

    public static Message system(String content) {
        return new Message(Kind.SYSTEM, content, null, null, null, null);
    }

    public static Message user(String content) {
        return new Message(Kind.USER, content, null, null, null, null);
    }

    public static Message toolResult(String callId, String toolName, String content) {
        return new Message(Kind.TOOL, content, null, callId, toolName, null);
    }

    /** The model's turn, as the conversation keeps it. */
    public static Message assistant(ModelResponse reply) {
        boolean silent = reply.content().isBlank() && reply.toolCalls().isEmpty() && reply.replay() == null;
        return new Message(Kind.ASSISTANT, silent ? "(no answer)" : reply.content(), reply.toolCalls(), null, null,
                reply.replay());
    }

    public boolean hasToolCalls() {
        return !toolCalls.isEmpty();
    }
}
