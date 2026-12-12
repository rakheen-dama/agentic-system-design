package com.agenticsystemdesign.agentsandharnesses.contracts;

import java.util.List;

/**
 * Input of {@code ModelActivities.nextTurn}: ask the model for its next turn of the run.
 *
 * @param runId        the workflow id; the activity reads the run record for it
 * @param turn         1-based model turn of this run (the turn cap counts these)
 * @param seq          the first run-record seq this call may use. If {@code harnessNotes} is non-empty they are
 *                     recorded at {@code seq} as one harness message and the reply at {@code seq + 1}; otherwise
 *                     the reply is at {@code seq}. {@link ModelTurn#seq()} says which. A retried call finds its
 *                     reply already recorded and returns it without calling the model again
 * @param maxCostUsd   what this call may cost at most, retries included (what's left of the run's budget)
 * @param harnessNotes lines from the harness for the model this turn (wrap up, repeated call, refused call...)
 * @param scope        the tools offered this turn
 * @param subagent     a turn of the read-only subagent (its own record, its own prompt)
 */
public record ModelTurnRequest(String runId, int turn, int seq, double maxCostUsd, List<String> harnessNotes,
                               ToolScope scope, boolean subagent) {

    public ModelTurnRequest {
        harnessNotes = harnessNotes == null ? List.of() : List.copyOf(harnessNotes);
    }
}
