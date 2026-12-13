package com.agenticsystemdesign.agentsandharnesses.contracts;

import java.util.List;

/**
 * Input of {@code ModelActivities.nextTurn}: ask the model for its next turn of the run.
 *
 * <p><b>Run-record seqs of one turn</b> (the one place they are defined). The task is seq 0. A model turn starts at
 * {@code seq} and writes, in order: one tool result per {@code toolResults} entry, then the {@code harnessNotes} as
 * one harness message (if there are any), then the model's reply. The reply's seq comes back in
 * {@link ModelTurn#seq()}, and the workflow gives each tool call it schedules the next seq after it. So a turn with
 * two carried results and notes at seq 9 records results at 9 and 10, notes at 11, and the reply at 12; its first
 * tool activity is seq 13. A retried call writes the same entries at the same seqs (insert-if-absent) and finds its
 * reply already recorded, so it returns it without calling the model again.
 *
 * <p><b>Attempts.</b> The workflow, not Temporal, retries a model call: each attempt is its own activity (one try of
 * the activity), with the same seq, the next {@code attempt} number and a {@code maxCostUsd} of what is left after
 * every earlier attempt was charged.
 *
 * @param runId        the workflow id; the activity reads the run record for it
 * @param turn         1-based model turn of this run (the turn cap counts these)
 * @param seq          the first run-record seq this call may use (see above)
 * @param attempt      1 for the first attempt at this turn, then 2, 3... (logged with every try in the trace)
 * @param maxCostUsd   what this attempt may cost at most, its in-process retries included (what's left of the run's
 *                     budget)
 * @param toolResults  results for the previous turn's calls that no tool activity answered, in call order
 * @param harnessNotes lines from the harness for the model this turn (wrap up, repeated call, no tool called...)
 * @param scope        the tools offered this turn
 * @param limits       the run's limits: the reply's {@code max_tokens} and the turn cap the context's compaction
 *                     rule counts from
 * @param subagent     a turn of the read-only subagent (its own record, its own prompt)
 */
public record ModelTurnRequest(String runId, int turn, int seq, int attempt, double maxCostUsd,
                               List<HarnessResult> toolResults, List<String> harnessNotes, ToolScope scope,
                               Limits limits, boolean subagent) {

    public ModelTurnRequest {
        toolResults = toolResults == null ? List.of() : List.copyOf(toolResults);
        harnessNotes = harnessNotes == null ? List.of() : List.copyOf(harnessNotes);
    }

    /** The seq of the model's reply: after the carried results and the notes (see above). */
    public int replySeq() {
        return seq + toolResults.size() + (harnessNotes.isEmpty() ? 0 : 1);
    }
}
