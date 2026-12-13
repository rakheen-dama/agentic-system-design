package com.agenticsystemdesign.evals.agent;

import java.util.List;

/**
 * What one conversation turn produced: the reply, how the run ended, the trace, and what it cost.
 *
 * @param reply     the text the customer would see (empty if the run never replied)
 * @param latencyMs wall clock from the customer's message to the reply
 */
public record AgentResult(String reply, Outcome outcome, List<TraceEvent> trace, int modelCalls, long inputTokens,
                          long outputTokens, double costUsd, long latencyMs) {

    public AgentResult {
        reply = reply == null ? "" : reply;
        trace = List.copyOf(trace);
    }

    public enum Outcome {
        REPLIED,
        /** Used every turn it was allowed without replying. */
        STEP_LIMIT,
        /** Too many malformed tool calls in a row. */
        REPAIR_LIMIT,
        /** The gateway refused a call: the budget would have been exceeded. */
        BUDGET,
        /** The model failed after retries. */
        MODEL_ERROR
    }
}
