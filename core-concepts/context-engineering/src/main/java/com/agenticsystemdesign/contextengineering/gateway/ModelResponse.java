package com.agenticsystemdesign.contextengineering.gateway;

import java.util.List;

/**
 * What came back from one model call, in the same shape for every provider.
 *
 * @param content    the answer text (may be empty when the model only asked for tools)
 * @param reasoning  the model's scratchpad, kept apart and never shown to end users
 * @param toolCalls  tools the model asked for; non-empty means its turn ended to wait for them
 * @param compaction the summary, when this was a provider compaction call
 * @param costUsd    filled in by the gateway from the price table
 */
public record ModelResponse(String provider, String model, String content, String reasoning,
                            List<ToolCall> toolCalls, FinishReason finishReason, Usage usage, Timings timings,
                            CompactionBlock compaction, double costUsd) {

    public ModelResponse {
        content = content == null ? "" : content;
        reasoning = reasoning == null ? "" : reasoning;
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
        usage = usage == null ? Usage.NONE : usage;
        timings = timings == null ? Timings.NONE : timings;
    }

    public ModelResponse withCost(double usd) {
        return new ModelResponse(provider, model, content, reasoning, toolCalls, finishReason, usage, timings,
                compaction, usd);
    }

    /** The assistant message to append to the conversation: the text and any tool requests, as one turn. */
    public Message toMessage() {
        return Message.assistant(content, toolCalls);
    }

    public enum FinishReason {
        STOP, TOOL_CALLS, LENGTH,
        /** The length limit ran out while the model was still reasoning: there is no answer at all. */
        REASONING_TRUNCATED,
        /** A compaction call returned its summary. */
        COMPACTION;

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
     * Token counts. {@code inputTokens} is the whole prompt, including the part served from the provider's prompt
     * cache ({@code cachedInputTokens}) or written to it ({@code cacheWriteTokens}). {@code outputTokens} includes
     * {@code reasoningTokens}.
     */
    public record Usage(int inputTokens, int outputTokens, int cachedInputTokens, int cacheWriteTokens,
                        int reasoningTokens) {

        public static final Usage NONE = new Usage(0, 0, 0, 0, 0);

        public int freshInputTokens() {
            return Math.max(0, inputTokens - cachedInputTokens);
        }
    }

    /**
     * Where the time went, in milliseconds; -1 when the provider doesn't report it.
     *
     * @param prefillMs reading the prompt (Ollama's prompt_eval_duration)
     * @param decodeMs  generating the output (Ollama's eval_duration)
     * @param totalMs   the whole call, wall clock, as our client saw it
     */
    public record Timings(long loadMs, long prefillMs, long decodeMs, long totalMs) {

        public static final Timings NONE = new Timings(-1, -1, -1, -1);
    }
}
