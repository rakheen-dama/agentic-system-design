package com.agenticsystemdesign.llmfundamentals.gateway;

import java.util.List;

/**
 * What came back from one model call, in the same shape for every provider.
 *
 * @param content   the answer; the only text an end user should ever see
 * @param reasoning the model's scratchpad (empty when thinking is off); kept apart, never shown to end users
 * @param logprobs  per answer token, the chosen token and its top alternatives (empty unless requested)
 * @param costUsd   filled in by the gateway from the price table
 */
public record ModelResponse(
        String provider,
        String model,
        String content,
        String reasoning,
        FinishReason finishReason,
        Usage usage,
        Timings timings,
        List<TokenLogprob> logprobs,
        double costUsd) {

    public ModelResponse {
        content = content == null ? "" : content;
        reasoning = reasoning == null ? "" : reasoning;
        logprobs = logprobs == null ? List.of() : List.copyOf(logprobs);
    }

    public ModelResponse withCost(double usd) {
        return new ModelResponse(provider, model, content, reasoning, finishReason, usage, timings, logprobs, usd);
    }

    public enum FinishReason {
        /** The model finished its answer. */
        STOP,
        /** The length limit cut the answer off. */
        LENGTH,
        /** The length limit was used up while the model was still reasoning: there is no answer at all. */
        REASONING_TRUNCATED;

        /** Providers only say "stop" or "length"; an empty answer after reasoning is the case worth naming. */
        public static FinishReason of(boolean hitLengthLimit, String content, String reasoning) {
            if (!hitLengthLimit) {
                return STOP;
            }
            boolean noAnswer = content == null || content.isBlank();
            boolean reasoned = reasoning != null && !reasoning.isBlank();
            return noAnswer && reasoned ? REASONING_TRUNCATED : LENGTH;
        }
    }

    /**
     * Token counts. {@code inputTokens} is the whole prompt, including any part served from the provider's
     * prompt cache ({@code cachedInputTokens}) or written to it ({@code cacheWriteTokens}).
     * {@code outputTokens} includes {@code reasoningTokens}: both are generated, and both are billed as output.
     */
    public record Usage(int inputTokens, int outputTokens, int cachedInputTokens, int cacheWriteTokens,
                        int reasoningTokens) {

        public static final Usage NONE = new Usage(0, 0, 0, 0, 0);
    }

    /**
     * Where the time went, in milliseconds; -1 when the provider doesn't report it.
     *
     * @param loadMs         loading the model into memory (a cold start)
     * @param prefillMs      processing the prompt (Ollama's prompt_eval_duration)
     * @param decodeMs       generating the output, one token at a time (Ollama's eval_duration)
     * @param firstTokenMs   from sending the request to the first generated token, reasoning or answer
     * @param firstContentMs from sending the request to the first answer token: what a user waits for
     * @param totalMs        the whole call, wall clock
     */
    public record Timings(long loadMs, long prefillMs, long decodeMs, long firstTokenMs, long firstContentMs,
                          long totalMs) {

        public static final Timings NONE = new Timings(-1, -1, -1, -1, -1, -1);
    }

    /** One generated token with its log probability, and the most likely alternatives at that position. */
    public record TokenLogprob(String token, double logprob, List<TokenLogprob> top) {

        public TokenLogprob {
            top = top == null ? List.of() : List.copyOf(top);
        }

        public double probability() {
            return Math.exp(logprob);
        }
    }
}
