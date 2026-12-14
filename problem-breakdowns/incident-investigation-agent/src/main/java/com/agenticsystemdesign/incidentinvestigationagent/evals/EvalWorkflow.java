package com.agenticsystemdesign.incidentinvestigationagent.evals;

import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;

/**
 * One eval run ({@code eval-<run_id>}) on queue {@code investigations}. Guarantee: Temporal owns the run, so a trial
 * is graded only after its investigation ended, the cap is checked from recorded spend before every new trial, and a
 * failed step (the database away) is retried rather than leaving the run RUNNING.
 */
@WorkflowInterface
public interface EvalWorkflow {

    static String id(String runId) {
        return "eval-" + runId;
    }

    @WorkflowMethod
    void run(String runId);
}
