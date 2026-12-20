package com.agenticsystemdesign.exceptionhandlingrecovery.plan;

import com.agenticsystemdesign.exceptionhandlingrecovery.booking.PlanRequest;
import io.temporal.workflow.QueryMethod;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;

/**
 * One plan, from the request to the closing report. To call it off, cancel the workflow; never terminate it, because
 * then nothing is undone.
 */
@WorkflowInterface
public interface PlanWorkflow {

    String TASK_QUEUE = "plans";

    record PlanInput(PlanRequest request, Spend.Limits limits) { }

    /** Returns nothing: a workflow that was asked to cancel closes as Canceled, and Temporal drops what it returned. */
    @WorkflowMethod
    void organise(PlanInput input);

    /** Also answers once the plan is closed, for as long as Temporal keeps it. */
    @QueryMethod
    PlanView view();
}
