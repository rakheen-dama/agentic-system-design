package com.agenticsystemdesign.quarantinedreader.gateway;

import java.util.List;

/**
 * What came back from one model call, in the same shape for every provider. The adapter fills in everything except
 * {@code latencyMs} and {@code costUsd}: the gateway measures and prices the call.
 *
 * @param content   the answer; may be empty when the model only asked for tools
 * @param reasoning the model's scratchpad, kept apart and never shown to end users
 * @param latencyMs wall clock, so it includes time spent waiting for other calls to finish
 * @param modelMs   the time the model itself worked on this call, without that wait; -1 if not reported
 */
public record ModelResponse(String model, String content, String reasoning, List<ToolCall> toolCalls,
                            FinishReason finishReason, Usage usage, long latencyMs, long modelMs, double costUsd) {

    /** {@code LENGTH}: the reply hit its limit, so it is cut off, or missing if reasoning used the limit up. */
    public enum FinishReason { STOP, TOOL_CALLS, LENGTH }

    /** Cached tokens are part of the input count, reasoning tokens part of the output count. */
    public record Usage(int inputTokens, int outputTokens, int cachedInputTokens, int reasoningTokens) {

        public Usage {
            // More cached than read can't be true, and would make a call cost less than nothing.
            cachedInputTokens = Math.min(cachedInputTokens, inputTokens);
        }
    }

    public ModelResponse {
        toolCalls = List.copyOf(toolCalls);
    }

    ModelResponse measured(long latencyMs, double costUsd) {
        return new ModelResponse(model, content, reasoning, toolCalls, finishReason, usage, latencyMs, modelMs,
                costUsd);
    }

    /** The assistant message to append to the conversation: the text and any tool requests, as one turn. */
    public Message toMessage() {
        return Message.assistant(content, toolCalls);
    }
}
