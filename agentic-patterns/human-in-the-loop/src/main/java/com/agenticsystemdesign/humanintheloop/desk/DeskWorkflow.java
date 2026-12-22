package com.agenticsystemdesign.humanintheloop.desk;

import com.agenticsystemdesign.humanintheloop.card.Decision;
import io.temporal.workflow.UpdateMethod;
import io.temporal.workflow.UpdateValidatorMethod;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;

/** One run: a customer's message, from the agent's first turn to its draft reply. The workflow's id is the run's. */
@WorkflowInterface
public interface DeskWorkflow {

    String TASK_QUEUE = "box-office";

    @WorkflowMethod
    void run(DeskRequest request);

    /** A person's decision. Returns when it counts; a refused one throws, and never reaches the run's history. */
    @UpdateMethod
    void decide(Decision decision);

    @UpdateValidatorMethod(updateName = "decide")
    void mayDecide(Decision decision);
}
