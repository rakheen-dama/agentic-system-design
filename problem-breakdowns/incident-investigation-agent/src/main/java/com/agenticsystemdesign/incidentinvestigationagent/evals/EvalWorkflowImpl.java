package com.agenticsystemdesign.incidentinvestigationagent.evals;

import com.agenticsystemdesign.incidentinvestigationagent.evals.EvalActivities.Plan;
import com.agenticsystemdesign.incidentinvestigationagent.evals.Replays.ReplayAlert;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.InvestigationWorkflow;
import io.temporal.activity.ActivityOptions;
import io.temporal.api.enums.v1.ParentClosePolicy;
import io.temporal.api.enums.v1.WorkflowIdReusePolicy;
import io.temporal.common.RetryOptions;
import io.temporal.failure.ChildWorkflowFailure;
import io.temporal.workflow.ChildWorkflowOptions;
import io.temporal.workflow.Workflow;
import java.time.Duration;

/**
 * Runs versions side by side on the same cases and trials, one investigation at a time (one model resident on
 * Ollama; parallel runs would also skew latency), and one run at a time, in the order they were started. Per trial:
 * the cap is checked from recorded spend, the case realm is made (once per case), the investigation and its trial row
 * are written in one transaction, the investigation runs as a child workflow and is awaited (it always ends: hard
 * limits), and only then is it graded. Trials left unstarted at the cap are named in the report.
 */
public class EvalWorkflowImpl implements EvalWorkflow {

    private static final Duration TURN_POLL = Duration.ofSeconds(10);

    /** Database and world work: retried until it succeeds, so a database away delays the run, never strands it. */
    private final EvalActivities steps = Workflow.newActivityStub(EvalActivities.class, ActivityOptions.newBuilder()
            .setStartToCloseTimeout(Duration.ofMinutes(5))
            .setRetryOptions(RetryOptions.newBuilder().setMaximumInterval(Duration.ofMinutes(1)).build())
            .build());

    @Override
    public void run(String runId) {
        while (steps.earlierRunUnfinished(runId)) {
            Workflow.sleep(TURN_POLL);
        }
        Plan plan = steps.plan(runId);
        String stopped = null;
        cases:
        for (String caseId : plan.caseIds()) {
            ReplayAlert alert = null;
            for (int trial = 1; trial <= plan.trials(); trial++) {
                for (String version : plan.versions()) {
                    if (!steps.capHolds(runId)) {
                        stopped = "cap $%s reached: trials from %s (version %s, trial %d) on were not started"
                                .formatted(plan.capUsd(), caseId, version, trial);
                        break cases;
                    }
                    if (alert == null) {
                        alert = steps.prepare(caseId);
                    }
                    String inv = steps.begin(runId, caseId, alert, version, trial);
                    investigate(inv);
                    steps.grade(runId, caseId, version, trial, inv);
                }
            }
        }
        steps.finish(runId, stopped);
    }

    /** The investigation as a child (id = investigation id, as intake starts them), awaited until it ends. */
    private void investigate(String inv) {
        InvestigationWorkflow child = Workflow.newChildWorkflowStub(InvestigationWorkflow.class,
                ChildWorkflowOptions.newBuilder()
                        .setWorkflowId(inv)
                        .setTaskQueue(InvestigationWorkflow.TASK_QUEUE)
                        .setWorkflowIdReusePolicy(WorkflowIdReusePolicy.WORKFLOW_ID_REUSE_POLICY_REJECT_DUPLICATE)
                        .setParentClosePolicy(ParentClosePolicy.PARENT_CLOSE_POLICY_ABANDON) // it closes its own budget
                        .build());
        try {
            child.run(inv);
        } catch (ChildWorkflowFailure failed) {
            // its own steps ran out of retries: the trial is graded as it stands
        }
    }
}
