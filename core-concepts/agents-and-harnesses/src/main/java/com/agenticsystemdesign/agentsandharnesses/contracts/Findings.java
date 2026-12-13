package com.agenticsystemdesign.agentsandharnesses.contracts;

import java.util.List;

/**
 * What a run learned, kept whatever way it ends (saved in a detached scope, so a cancelled run keeps them too).
 * Also all a subagent returns: findings, never files.
 *
 * @param notes    the harness's note lines (tool outcomes, decisions, failed attempts)
 * @param lastText the model's last text
 * @param verdict  the last verdict, or null if nothing was verified
 * @param spentUsd what the run spent on model calls, failed attempts included: a parent charges a subagent this,
 *                 never more than the slice it gave it
 */
public record Findings(List<String> notes, String lastText, Verdict verdict, double spentUsd) {

    public Findings {
        notes = notes == null ? List.of() : List.copyOf(notes);
    }
}
