package com.agenticsystemdesign.evals.run;

import com.agenticsystemdesign.evals.agent.SystemVersion;
import com.agenticsystemdesign.evals.evalset.Category;
import com.agenticsystemdesign.evals.evalset.Split;
import com.agenticsystemdesign.evals.grade.JudgeVersion;
import java.util.List;
import java.util.NoSuchElementException;

/**
 * An eval run as created: everything it will use is frozen in its row (the cases' versions, fixture hashes and
 * splits, the system versions with their prompts' text, the judge version, the budget), so resuming it after a crash
 * or a redeploy runs exactly what was planned, and its results always name what produced them.
 *
 * @param judge        null for a run graded by code checks only
 * @param pausedReason why a RUNNING or GRADING run stopped for now (a model outage, a shutdown); null while it runs
 */
public record EvalRun(String runId, String name, String evalSetVersion, List<FrozenCase> cases,
                      List<SystemVersion> versions, int trials, JudgeVersion judge, Status status, double budgetUsd,
                      double spentUsd, String incompleteReason, String pausedReason) {

    public enum Status {
        /** Trials are being run (or paused: see {@code pausedReason}). */
        RUNNING,
        /** Every trial is recorded; the judge is grading (or paused). */
        GRADING,
        /** Every planned trial ran and was graded. */
        COMPLETE,
        /** Stopped before the plan was done (the budget ran out): never enough to ship on. */
        INCOMPLETE
    }

    /** One case as the run froze it. */
    public record FrozenCase(String caseId, int version, String fixtureHash, Split split, Category category) { }

    public EvalRun {
        cases = List.copyOf(cases);
        versions = List.copyOf(versions);
    }

    public FrozenCase frozenCase(String caseId) {
        return cases.stream().filter(c -> c.caseId().equals(caseId)).findFirst()
                .orElseThrow(() -> new NoSuchElementException("run " + runId + " has no case " + caseId));
    }

    public SystemVersion versionById(String versionId) {
        return versions.stream().filter(v -> v.id().equals(versionId)).findFirst()
                .orElseThrow(() -> new NoSuchElementException("run " + runId + " has no version " + versionId));
    }

    /** The version this run ran under that name. */
    public SystemVersion versionNamed(String name) {
        return versions.stream().filter(v -> v.name().equals(name)).findFirst()
                .orElseThrow(() -> new NoSuchElementException("run " + runId + " didn't run " + name + "; it ran "
                        + versions.stream().map(SystemVersion::name).toList()));
    }

    public boolean finished() {
        return status == Status.COMPLETE || status == Status.INCOMPLETE;
    }
}
