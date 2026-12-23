package com.agenticsystemdesign.incidentinvestigationagent.gateway;

import java.util.List;

/**
 * What came back from one model call, in the same shape for every provider.
 *
 * @param content   the answer text (may be empty when the model only asked for tools)
 * @param reasoning the model's scratchpad, kept apart and never shown to responders
 * @param toolCalls tools the model asked for; non-empty means its turn ended to wait for them
 * @param costUsd   filled in by the gateway from the price table
 * @param replay    what the provider needs back while the conversation goes on, or null
 */
public record ModelResponse(String provider, String model, String content, String reasoning,
                            List<ToolCall> toolCalls, FinishReason finishReason, Usage usage, long latencyMs,
                            double costUsd, Message.Replay replay) {

    public ModelResponse(String provider, String model, String content, String reasoning, List<ToolCall> toolCalls,
                         FinishReason finishReason, Usage usage, long latencyMs, double costUsd) {
        this(provider, model, content, reasoning, toolCalls, finishReason, usage, latencyMs, costUsd, null);
    }

    public ModelResponse {
        content = content == null ? "" : content;
        reasoning = reasoning == null ? "" : reasoning;
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
        usage = usage == null ? Usage.NONE : usage;
    }

    public ModelResponse withCost(double usd) {
        return new ModelResponse(provider, model, content, reasoning, toolCalls, finishReason, usage, latencyMs, usd, replay);
    }

    public enum FinishReason {
        STOP, TOOL_CALLS, LENGTH,
        /** The length limit ran out while the model was still reasoning: there is no answer at all. */
        REASONING_TRUNCATED;

        public static FinishReason of(boolean hitLengthLimit, boolean calledTools, String content, String reasoning) {
            if (calledTools) {
                return TOOL_CALLS;
            }
            if (!hitLengthLimit) {
                return STOP;
            }
            boolean noAnswer = content == null || content.isBlank();
            return noAnswer && reasoning != null && !reasoning.isBlank() ? REASONING_TRUNCATED : LENGTH;
        }
    }

    /**
     * Token counts: {@code inputTokens} includes cached and cache-written ones, {@code outputTokens} includes
     * reasoning.
     */
    public record Usage(int inputTokens, int outputTokens, int cachedInputTokens, int cacheWriteTokens,
                        int reasoningTokens) {

        public static final Usage NONE = new Usage(0, 0, 0, 0, 0);
    }
}
