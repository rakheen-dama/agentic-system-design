package com.agenticsystemdesign.guiagent.agent;

import com.agenticsystemdesign.guiagent.run.Run;

/**
 * What the coordinator is told. Every text is written by code from what happened, except {@code ANSWERED}, which quotes
 * the model and says so.
 *
 * @param card only for {@code HELD}
 */
public record TaskReply(String runId, Kind kind, String text, Card card, int modelCalls, double costUsd) {

    public enum Kind {
        /** A card waits for a person; the browser stays open. */
        HELD,
        /** A freshly loaded page shows that this row changed as expected. */
        DONE,
        /** Nothing was pressed: no row reads as the one that was approved any more. */
        REFUSED,
        /** A press may have landed, and a fresh page doesn't show it: a person looks. Never pressed again. */
        UNPROVEN,
        DECLINED,
        /** A limit or a failure ended the run while no listed button can have been pressed. */
        STOPPED,
        /** The model's own sentence, quoted. */
        ANSWERED
    }

    static TaskReply of(Run run, Kind kind, String text) {
        return of(run, kind, text, null);
    }

    static TaskReply of(Run run, Kind kind, String text, Card card) {
        Run.Totals totals = run.totals();
        run.record("REPLY", java.util.Map.of("kind", kind.name(), "text", text));
        return new TaskReply(run.id(), kind, text, card, totals.calls(), totals.costUsd());
    }
}
