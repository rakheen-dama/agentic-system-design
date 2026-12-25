package com.agenticsystemdesign.dataanalystagent.gateway;

/**
 * What came back from one model call, in the same shape for every provider. The adapter fills in everything except
 * {@code latencyMs} and {@code costUsd}: the gateway measures and prices the call.
 *
 * @param latencyMs wall clock, so it includes time spent waiting for other calls to finish
 */
public record ModelResponse(String model, String content, FinishReason finishReason, Usage usage, long latencyMs,
                            double costUsd) {

    /** {@code LENGTH}: the reply hit its limit, so it is cut off. */
    public enum FinishReason { STOP, LENGTH }

    /** Cached tokens are part of the input count. */
    public record Usage(int inputTokens, int outputTokens, int cachedInputTokens) {

        public Usage {
            // More cached than read can't be true, and would make a call cost less than nothing.
            cachedInputTokens = Math.min(cachedInputTokens, inputTokens);
        }
    }

    ModelResponse measured(long latencyMs, double costUsd) {
        return new ModelResponse(model, content, finishReason, usage, latencyMs, costUsd);
    }

    /** The assistant message to append to the conversation. */
    public Message toMessage() {
        return Message.assistant(content);
    }
}
