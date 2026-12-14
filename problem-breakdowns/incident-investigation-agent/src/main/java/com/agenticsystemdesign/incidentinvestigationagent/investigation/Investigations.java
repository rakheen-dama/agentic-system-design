package com.agenticsystemdesign.incidentinvestigationagent.investigation;

import io.temporal.api.enums.v1.WorkflowIdConflictPolicy;
import io.temporal.api.enums.v1.WorkflowIdReusePolicy;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowExecutionAlreadyStarted;
import io.temporal.client.WorkflowOptions;
import org.springframework.stereotype.Component;

/**
 * Starts an investigation's workflow (id = investigation id). Safe to call again: a running workflow is used as is,
 * and a closed one is never started a second time (the dev server keeps a closed workflow 24 h, so intake also
 * dedupes on the alert row, never on the workflow id alone).
 */
@Component
public class Investigations {

    private final WorkflowClient client;

    Investigations(WorkflowClient client) {
        this.client = client;
    }

    public void start(String investigationId) {
        InvestigationWorkflow workflow = client.newWorkflowStub(InvestigationWorkflow.class,
                WorkflowOptions.newBuilder()
                        .setWorkflowId(investigationId)
                        .setTaskQueue(InvestigationWorkflow.TASK_QUEUE)
                        .setWorkflowIdConflictPolicy(WorkflowIdConflictPolicy.WORKFLOW_ID_CONFLICT_POLICY_USE_EXISTING)
                        .setWorkflowIdReusePolicy(WorkflowIdReusePolicy.WORKFLOW_ID_REUSE_POLICY_REJECT_DUPLICATE)
                        .build());
        try {
            WorkflowClient.start(workflow::run, investigationId);
        } catch (WorkflowExecutionAlreadyStarted closed) {
            // It ran and finished: nothing to start.
        }
    }

    /** A related alert joined the investigation (intake's correlation). */
    public void attachAlert(String investigationId, String alertId) {
        client.newWorkflowStub(InvestigationWorkflow.class, investigationId).alertAttached(alertId);
    }
}
