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
        /**
         * A failure that is the request's own and would happen again (a context overflow, a 4xx the provider won't
         * retry): this version's defect, recorded like any other ending.
         */
        MODEL_ERROR,
        /**
         * The model couldn't be reached (retries exhausted on 429, 5xx or the network) or the thread was interrupted:
         * says nothing about the version. An eval run records no trial for it and pauses ({@code EvalRunner}).
         */
        MODEL_UNAVAILABLE
    }
}
