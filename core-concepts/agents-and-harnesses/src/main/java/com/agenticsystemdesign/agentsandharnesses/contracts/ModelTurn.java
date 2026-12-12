package com.agenticsystemdesign.agentsandharnesses.contracts;

import java.util.List;

/**
 * The model's turn, recorded before it is returned.
 *
 * @param seq          where the reply sits in the run record
 * @param toolCalls    the calls the model asked for, in its order; empty if it only wrote text
 * @param text         what it wrote (never its reasoning), possibly empty
 * @param usage        tokens and latency of the successful attempt
 * @param costUsd      what the call actually cost, failed attempts included
 * @param worstCaseUsd what the gateway reserved for it before calling (input estimate + max output, per attempt)
 * @param attempt      the activity attempt that produced it (1 unless Temporal retried)
 */
public record ModelTurn(int seq, List<ToolCall> toolCalls, String text, Usage usage, double costUsd,
                        double worstCaseUsd, int attempt) {

    public ModelTurn {
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
        text = text == null ? "" : text;
    }
}
