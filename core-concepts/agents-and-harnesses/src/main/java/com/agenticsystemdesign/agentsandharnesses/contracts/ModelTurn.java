package com.agenticsystemdesign.agentsandharnesses.contracts;

import java.util.List;

/**
 * The model's turn, recorded before it is returned.
 *
 * @param seq          where the reply sits in the run record
 * @param toolCalls    the calls the model asked for, in its order; empty if it only wrote text
 * @param text         what it wrote (never its reasoning), possibly empty
 * @param usage        tokens and latency of the try that answered
 * @param costUsd      what this attempt was charged: the reply at its cost, failed tries at their worst case; 0 when
 *                     the reply was recorded by an earlier attempt (that attempt was charged already)
 * @param worstCaseUsd the worst case of one try (input estimate + max output), what each try reserved
 * @param attempt      the attempt that produced it (see {@link ModelTurnRequest#attempt()})
 */
public record ModelTurn(int seq, List<ToolCall> toolCalls, String text, Usage usage, double costUsd,
                        double worstCaseUsd, int attempt) {

    public ModelTurn {
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
        text = text == null ? "" : text;
    }
}
