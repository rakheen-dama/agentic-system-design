package com.agenticsystemdesign.personalassistant.conversation;

import com.agenticsystemdesign.personalassistant.cell.Cell;
import com.agenticsystemdesign.personalassistant.cell.CellRegistry;
import com.agenticsystemdesign.personalassistant.conversation.ConversationWorkflow.ConversationState;
import io.temporal.api.enums.v1.WorkflowIdConflictPolicy;
import io.temporal.client.UpdateOptions;
import io.temporal.client.WithStartWorkflowOperation;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import io.temporal.client.WorkflowUpdateStage;
import org.springframework.stereotype.Component;

/**
 * The front door's way in: an Update-with-start on {@code conv-<user>} (started on the user's cell queue if it isn't
 * running, joined if it is) that returns once the message is saved, before any reply (the lesson's
 * {@code POST /messages -> 202}). The benchmark posts its cases' messages the same way.
 */
@Component
public class Conversations {

    private final WorkflowClient client;
    private final CellRegistry cells;

    Conversations(WorkflowClient client, CellRegistry cells) {
        this.client = client;
        this.cells = cells;
    }

    /** @return the saved message's seq in the user's event log */
    public long post(String userId, String text) {
        cells.cell(userId); // the user's cell, and so its worker, exists first (UnknownUserException if not)
        ConversationWorkflow conversation = client.newWorkflowStub(ConversationWorkflow.class,
                WorkflowOptions.newBuilder()
                        .setWorkflowId(ConversationWorkflow.id(userId))
                        .setTaskQueue(Cell.taskQueue(userId))
                        .setWorkflowIdConflictPolicy(WorkflowIdConflictPolicy.WORKFLOW_ID_CONFLICT_POLICY_USE_EXISTING)
                        .build());
        return WorkflowClient.executeUpdateWithStart(conversation::postMessage, text,
                UpdateOptions.<Long>newBuilder().setWaitForStage(WorkflowUpdateStage.COMPLETED).build(),
                new WithStartWorkflowOperation<>(conversation::run, (ConversationState) null));
    }
}
