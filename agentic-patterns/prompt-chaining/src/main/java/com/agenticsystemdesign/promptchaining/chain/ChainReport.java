package com.agenticsystemdesign.promptchaining.chain;

import com.agenticsystemdesign.promptchaining.check.TextKind;
import java.util.List;
import java.util.Map;

/**
 * What a chain's latest pass did.
 *
 * @param notes     the curator's notes as this chain knows them, corrections included
 * @param stoppedAt the step that didn't pass, or null
 * @param problems  why it stopped
 * @param texts     the three texts of a pass that is DONE; otherwise empty, whatever an earlier pass wrote
 */
public record ChainReport(String id, String runId, String exhibit, List<String> notes, Status status, String stoppedAt,
                          List<String> problems, List<Step> steps, Map<TextKind, String> texts) {

    public enum Status { RUNNING, DONE, STOPPED }

    /**
     * @param reused   the reply came from an earlier pass, so this one didn't call the model
     * @param repaired it passed at the second try only. For the facts, that is what a person should look at first
     */
    public record Step(String name, boolean reused, boolean repaired, List<Attempt> attempts) { }

    /** @param problems what the gate said; empty if the reply passed */
    public record Attempt(String reply, List<String> problems) { }
}
