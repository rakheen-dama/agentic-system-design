package com.agenticsystemdesign.incidentinvestigationagent.evidence;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * The investigation's evidence. Guarantees: only the harness appends (tools, the sandbox), nothing is updated or
 * deleted, seqs run 1, 2, 3 per investigation, and a call's result is saved once (a retried activity gets the first
 * attempt's row). Findings, leads, proposals, verdicts and updates cite evidence by
 * composite foreign key, so a conclusion can cite only this investigation's evidence; {@link #requireOwned} says so
 * before the insert, with a message the model can act on.
 */
public interface EvidenceStore {

    /** Numbers and saves the draft; a draft whose call key was saved before returns that row unchanged. */
    Evidence append(EvidenceDraft draft);

    Optional<Evidence> get(String investigationId, int seq);

    List<Evidence> list(String investigationId);

    /** @throws UnknownEvidenceException naming every seq this investigation doesn't have */
    void requireOwned(String investigationId, Collection<Integer> seqs);
}
