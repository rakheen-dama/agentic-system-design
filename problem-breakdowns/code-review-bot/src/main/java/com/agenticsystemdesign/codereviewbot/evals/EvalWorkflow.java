package com.agenticsystemdesign.codereviewbot.evals;

import com.agenticsystemdesign.codereviewbot.review.ReviewWorkflow;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;

/** One benchmark run: every trial is a review of its own, on the workflow that reviews real pull requests. */
@WorkflowInterface
public interface EvalWorkflow {

    @WorkflowMethod
    void run(String runId, int parallel, ReviewWorkflow.Limits limits);
}
