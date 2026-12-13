package com.agenticsystemdesign.agentsandharnesses.contracts;

import java.util.List;

/**
 * What a run learned, kept whatever way it ends (saved in a detached scope, so a cancelled run keeps them too).
 * Also all a subagent returns: findings, never files.
 *
 * @param notes    the harness's note lines (tool outcomes, decisions, failed attempts)
 * @param lastText the model's last text
 * @param verdict  the last verdict, or null if nothing was verified
 * @param spentUsd    what its model calls were metered at, as far as the run knows (the replies, and failed tries
 *                    at their worst case): a call that never came back is missing until the trace is read
 * @param reservedUsd what its budget counted: {@code spentUsd} plus, for each call that never came back, all that
 *                    call could have spent. A parent charges a subagent this, never more than the slice it gave it
 */
public record Findings(List<String> notes, String lastText, Verdict verdict, double spentUsd, double reservedUsd) {

    public Findings {
        notes = notes == null ? List.of() : List.copyOf(notes);
    }
}
