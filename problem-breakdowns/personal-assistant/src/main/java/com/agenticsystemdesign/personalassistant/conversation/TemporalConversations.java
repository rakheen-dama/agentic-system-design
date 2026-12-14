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
 * Plumbing, component 1: the front door's way into a user's conversation. An Update-with-start on {@code conv-<user>}
 * (started on the user's cell queue if it isn't running, joined if it is), which returns once the message is saved.
 */
@Component
class TemporalConversations implements Conversations {

    private final WorkflowClient client;
    private final CellRegistry cells;

    TemporalConversations(WorkflowClient client, CellRegistry cells) {
        this.client = client;
        this.cells = cells;
    }

    @Override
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
