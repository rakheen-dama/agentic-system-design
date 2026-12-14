package com.agenticsystemdesign.incidentinvestigationagent.verify;

import java.util.List;

/**
 * A verdict on one proposal, with the evidence it rests on.
 *
 * @param checkedBy TIMELINE (the pure check) or MODEL (the verifier)
 */
public record Verdict(String investigationId, int proposalSeq, VerdictKind verdict, String checkedBy, String reason,
                      List<Integer> evidenceSeqs) {

    public Verdict {
        evidenceSeqs = evidenceSeqs == null ? List.of() : List.copyOf(evidenceSeqs);
    }
}
