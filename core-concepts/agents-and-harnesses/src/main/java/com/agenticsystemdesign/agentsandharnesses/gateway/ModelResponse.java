package com.agenticsystemdesign.agentsandharnesses.gateway;

import java.util.List;

/**
 * What came back from one model call, in the same shape for every provider.
 *
 * @param content   the answer text (may be empty when the model only asked for tools)
 * @param reasoning the model's scratchpad, kept apart and never shown to end users
 * @param toolCalls tools the model asked for; non-empty means its turn ended to wait for them
 * @param costUsd   filled in by the gateway from the price table
 */
public record ModelResponse(String provider, String model, String content, String reasoning,
                            List<ToolCall> toolCalls, FinishReason finishReason, Usage usage, long totalMs,
                            double costUsd) {

    public ModelResponse {
        content = content == null ? "" : content;
        reasoning = reasoning == null ? "" : reasoning;
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
        usage = usage == null ? Usage.NONE : usage;
    }

    public ModelResponse withCost(double usd) {
        return new ModelResponse(provider, model, content, reasoning, toolCalls, finishReason, usage, totalMs, usd);
    }

    /** The assistant message to append to the conversation: the text and any tool requests, as one turn. */
    public Message toMessage() {
        return Message.assistant(content, toolCalls);
    }

    public enum FinishReason { STOP, TOOL_CALLS, LENGTH }

    /**
     * Token counts. {@code inputTokens} is the whole prompt, including the part served from the provider's prompt
     * cache ({@code cachedInputTokens}) or written to it ({@code cacheWriteTokens}).
     */
    public record Usage(int inputTokens, int outputTokens, int cachedInputTokens, int cacheWriteTokens) {

        public static final Usage NONE = new Usage(0, 0, 0, 0);
    }
}
