package com.agenticsystemdesign.personalassistant.memory;

import com.agenticsystemdesign.personalassistant.cell.Cell;
import com.agenticsystemdesign.personalassistant.memory.MemoryWorkflow.ForgetResult;
import io.temporal.api.enums.v1.WorkflowIdConflictPolicy;
import io.temporal.client.UpdateOptions;
import io.temporal.client.WithStartWorkflowOperation;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import io.temporal.client.WorkflowUpdateStage;
import org.springframework.stereotype.Component;

/**
 * Plumbing: the way into a user's memory workflow, started if it isn't running. A finished task run is a
 * signal-with-start (fire and forget: the job runs after the reply); a forget is an update-with-start that returns
 * what was removed once it ran.
 */
@Component
public class MemoryCommands {

    private final WorkflowClient client;

    MemoryCommands(WorkflowClient client) {
        this.client = client;
    }

    public void taskFinished(String userId, String taskId, int run) {
        MemoryWorkflow workflow = stub(userId);
        var request = client.newSignalWithStartRequest();
        request.add(workflow::run);
        request.add(workflow::taskFinished, taskId, run);
        client.signalWithStart(request);
    }

    public ForgetResult forget(String userId, String what) {
        MemoryWorkflow workflow = stub(userId);
        return WorkflowClient.executeUpdateWithStart(workflow::forget, what,
                UpdateOptions.<ForgetResult>newBuilder().setWaitForStage(WorkflowUpdateStage.COMPLETED).build(),
                new WithStartWorkflowOperation<>(workflow::run));
    }

    private MemoryWorkflow stub(String userId) {
        return client.newWorkflowStub(MemoryWorkflow.class, WorkflowOptions.newBuilder()
                .setWorkflowId(MemoryWorkflow.id(userId))
                .setTaskQueue(Cell.taskQueue(userId))
                .setWorkflowIdConflictPolicy(WorkflowIdConflictPolicy.WORKFLOW_ID_CONFLICT_POLICY_USE_EXISTING)
                .build());
    }
}
