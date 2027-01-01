package com.agenticsystemdesign.deepresearchagent.gateway;

import java.util.List;

/**
 * What came back from one model call, in the same shape for every provider. The adapter fills in everything except
 * {@code latencyMs} and {@code costUsd}: the gateway measures and prices the call.
 *
 * @param content   the answer; may be empty when the model only asked for tools
 * @param latencyMs wall clock, so it includes time spent waiting for other calls to finish
 * @param modelMs   the time the model itself worked on this call, without that wait; -1 if not reported
 * @param asItCame  the turn in its provider's own form, if it has to go back like that, or null
 */
public record ModelResponse(String model, String content, List<ToolCall> toolCalls,
                            FinishReason finishReason, Usage usage, long latencyMs, long modelMs, double costUsd,
                            Message.AsItCame asItCame) {

    /** {@code LENGTH}: the reply hit its limit, so it is cut off. */
    public enum FinishReason { STOP, TOOL_CALLS, LENGTH }

    /** Cached tokens are part of the input count, and what the model thought is part of the output count. */
    public record Usage(int inputTokens, int outputTokens, int cachedInputTokens, int thinkingTokens) {

        public Usage(int inputTokens, int outputTokens, int cachedInputTokens) {
            this(inputTokens, outputTokens, cachedInputTokens, 0);
        }

        public Usage {
            // More cached than read can't be true, and would make a call cost less than nothing.
            cachedInputTokens = Math.min(cachedInputTokens, inputTokens);
        }
    }

    public ModelResponse(String model, String content, List<ToolCall> toolCalls, FinishReason finishReason, Usage usage,
                         long latencyMs, long modelMs, double costUsd) {
        this(model, content, toolCalls, finishReason, usage, latencyMs, modelMs, costUsd, null);
    }

    public ModelResponse {
        toolCalls = List.copyOf(toolCalls);
    }

    ModelResponse measured(long latencyMs, double costUsd) {
        return new ModelResponse(model, content, toolCalls, finishReason, usage, latencyMs, modelMs, costUsd,
                asItCame);
    }

    /** The assistant message to append to the conversation: the text and any tool requests, as one turn. */
    public Message toMessage() {
        return new Message(Message.Role.ASSISTANT, content, toolCalls, null, null, asItCame);
    }
}
