package com.agenticsystemdesign.incidentinvestigationagent.evals;

import com.agenticsystemdesign.incidentinvestigationagent.evals.Replays.ReplayAlert;
import io.temporal.activity.ActivityInterface;
import java.math.BigDecimal;
import java.util.List;

/** What an eval run does outside its workflow. Every method is safe to retry. */
@ActivityInterface(namePrefix = "Eval")
public interface EvalActivities {

    /** The run's plan: its approved cases in order, its versions, its trials per case and version, its cap. */
    record Plan(List<String> caseIds, List<String> versions, int trials, BigDecimal capUsd) { }

    Plan plan(String runId);

    /** Whether a run started before this one is still unfinished: runs go one at a time, in order. */
    boolean earlierRunUnfinished(String runId);

    /** Whether the cap minus what the run has spent (and reserved) still holds a whole investigation's budget. */
    boolean capHolds(String runId);

    /** Makes the case realm (again each run, deterministically); returns the case's alert. */
    ReplayAlert prepare(String caseId);

    /**
     * The trial's investigation (QUEUED) and its trial row in one transaction; a retry finds the row and returns
     * its investigation.
     */
    String begin(String runId, String caseId, ReplayAlert alert, String version, int trial);

    /** Grades the trial from what its finished investigation reported (an update: idempotent). */
    void grade(String runId, String caseId, String version, int trial, String investigationId);

    /** Marks the run finished and writes its report files (before the commit, so FINISHED means written). */
    void finish(String runId, String stopped);
}
