package com.agenticsystemdesign.supportagent.gateway;

import java.util.List;

/**
 * What came back from one model call, in the same shape for every provider.
 *
 * @param content   the answer text (may be empty when the model only asked for tools)
 * @param reasoning the model's scratchpad, kept apart and never shown to the customer
 * @param toolCalls tools the model asked for; non-empty means its turn ended to wait for them
 * @param costUsd   filled in by the gateway from the price table
 * @param replay    what the provider needs back while the conversation goes on, or null
 */
public record ModelResponse(String provider, String model, String content, String reasoning,
                            List<ToolCall> toolCalls, FinishReason finishReason, Usage usage, Timings timings,
                            double costUsd, Message.Replay replay) {

    public ModelResponse(String provider, String model, String content, String reasoning, List<ToolCall> toolCalls,
                         FinishReason finishReason, Usage usage, Timings timings, double costUsd) {
        this(provider, model, content, reasoning, toolCalls, finishReason, usage, timings, costUsd, null);
    }

    public ModelResponse {
        content = content == null ? "" : content;
        reasoning = reasoning == null ? "" : reasoning;
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
        usage = usage == null ? Usage.NONE : usage;
        timings = timings == null ? Timings.NONE : timings;
    }

    public ModelResponse withCost(double usd) {
        return new ModelResponse(provider, model, content, reasoning, toolCalls, finishReason, usage, timings, usd, replay);
    }

    /** The assistant message to append to the conversation: the text and any tool requests, as one turn. */
    public Message toMessage() {
        return Message.assistant(content, toolCalls).withReplay(replay);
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

    /** Token counts: {@code inputTokens} includes cached and cache-written ones, {@code outputTokens} reasoning. */
    public record Usage(int inputTokens, int outputTokens, int cachedInputTokens, int cacheWriteTokens,
                        int reasoningTokens) {

        public static final Usage NONE = new Usage(0, 0, 0, 0, 0);
    }

    /**
     * Where the time went, in milliseconds; -1 when not known.
     *
     * @param ttftMs time to the first visible reply text (what the customer waits for), -1 if the call had none
     */
    public record Timings(long ttftMs, long prefillMs, long decodeMs, long totalMs) {

        public static final Timings NONE = new Timings(-1, -1, -1, -1);
    }
}
