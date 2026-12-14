package com.agenticsystemdesign.incidentinvestigationagent.evals;

import com.agenticsystemdesign.incidentinvestigationagent.investigation.CauseKind;

/**
 * A replay case: a scenario frozen at a cutoff (minutes relative to its alert) in a snapshot realm of its own, and
 * the cause a correct investigation names. Graded by code (kind + service + change id), never by a judge.
 *
 * @param expectedUnresolvable the right answer is to abstain (UNRESOLVED)
 * @param status               only APPROVED cases are run; a case from feedback starts as CANDIDATE
 * @param baitChangeId         the change a hasty investigator blames (partial credit when ruled out), or null
 */
public record EvalCase(String caseId, Split split, String scenario, int cutoffOffsetMin, CauseKind expectedKind,
                       String expectedService, String expectedChangeId, boolean expectedUnresolvable,
                       Status status, Origin origin, String sourceInvestigation, String baitChangeId) {

    public enum Split { TUNING, HELD_OUT }

    public enum Status { CANDIDATE, APPROVED }

    public enum Origin { SEEDED, FEEDBACK }

    /** The snapshot realm this case's investigations read. */
    public String realm() {
        return "case-" + caseId;
    }

    public ReplayGrader.Expected expected() {
        return new ReplayGrader.Expected(expectedKind == null ? null : expectedKind.name(), expectedService,
                expectedChangeId, expectedUnresolvable, baitChangeId);
    }
}
