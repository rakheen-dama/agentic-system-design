package com.agenticsystemdesign.evals.gateway;

import java.util.List;
import tools.jackson.databind.json.JsonMapper;

/**
 * One entry in the context. Chat APIs give us roles; on the GPU it all becomes one token sequence with role
 * markers between the parts (the lesson's "what goes into context").
 *
 * @param toolCalls  on an ASSISTANT message: the tools the model asked for (they end its turn)
 * @param toolCallId on a TOOL message: which call this is the result of
 */
public record Message(Role role, String content, List<ToolCall> toolCalls, String toolCallId, String toolName,
                      Replay replay) {

    /**
     * An assistant turn as its provider needs it back: Claude signs its thinking, and wants it returned unchanged while
     * a tool loop goes on. Nobody reads the content; whether it may still be sent is {@link SignedThinking}'s decision.
     *
     * @param prefix a fingerprint of everything that was sent before the turn
     * @param tokens what the thinking adds to the next prompt
     */
    public record Replay(String provider, String content, String prefix, int tokens) {

        private static final JsonMapper JSON = JsonMapper.builder().build();

        /** For a text column or an event's payload. */
        public String text() {
            return JSON.writeValueAsString(this);
        }

        /** @return null for null or blank: a turn that has none */
        public static Replay parse(String text) {
            return text == null || text.isBlank() ? null : JSON.readValue(text, Replay.class);
        }
    }

    public enum Role { SYSTEM, USER, ASSISTANT, TOOL }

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

    public Message withReplay(Replay r) {
        return new Message(role, content, toolCalls, toolCallId, toolName, r);
    }

    public boolean hasToolCalls() {
        return !toolCalls.isEmpty();
    }
}
