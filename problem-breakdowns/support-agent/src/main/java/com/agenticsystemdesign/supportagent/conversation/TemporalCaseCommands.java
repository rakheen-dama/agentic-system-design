package com.agenticsystemdesign.supportagent.conversation;

import com.agenticsystemdesign.supportagent.cases.CaseStore;
import com.agenticsystemdesign.supportagent.conversation.CaseWorkflow.ActionUpdate;
import com.agenticsystemdesign.supportagent.conversation.CaseWorkflow.CaseControl;
import com.agenticsystemdesign.supportagent.conversation.CaseWorkflow.CaseStart;
import com.agenticsystemdesign.supportagent.conversation.CaseWorkflow.ConfirmCommand;
import com.agenticsystemdesign.supportagent.conversation.CaseWorkflow.CustomerMessage;
import com.agenticsystemdesign.supportagent.conversation.CaseWorkflow.EvidenceCommand;
import com.agenticsystemdesign.supportagent.conversation.CaseWorkflow.MessageAck;
import com.agenticsystemdesign.supportagent.conversation.CaseWorkflow.RepCommand;
import com.agenticsystemdesign.supportagent.conversation.CaseWorkflow.RepDecision;
import com.agenticsystemdesign.supportagent.conversation.CaseWorkflow.RepMessage;
import io.temporal.api.enums.v1.WorkflowIdConflictPolicy;
import io.temporal.client.UpdateOptions;
import io.temporal.client.WithStartWorkflowOperation;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowException;
import io.temporal.client.WorkflowOptions;
import io.temporal.client.WorkflowUpdateStage;
import io.temporal.failure.ApplicationFailure;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/**
 * Plumbing: the controllers' way into a case's workflow. A customer message is an Update-with-start (the workflow is
 * started if it isn't running, and the message is saved before the call returns); everything else is an Update on the
 * running workflow, or the {@code control} query. A refused Update becomes {@link CaseCommandRefused}.
 */
@Component
class TemporalCaseCommands implements CaseCommands {

    private final WorkflowClient client;
    private final CaseStore cases;

    TemporalCaseCommands(WorkflowClient client, CaseStore cases) {
        this.client = client;
        this.cases = cases;
    }

    @Override
    public MessageAck postCustomerMessage(String customerId, String caseId, String clientMessageId, String text) {
        String id = caseId != null ? caseId : cases.openOrFind(customerId, clientMessageId).caseId();
        CaseWorkflow stub = client.newWorkflowStub(CaseWorkflow.class, WorkflowOptions.newBuilder()
                .setWorkflowId(CaseWorkflow.workflowId(id))
                .setTaskQueue(CaseWorkflow.TASK_QUEUE)
                .setWorkflowIdConflictPolicy(WorkflowIdConflictPolicy.WORKFLOW_ID_CONFLICT_POLICY_USE_EXISTING)
                .build());
        return refusable(() -> WorkflowClient.executeUpdateWithStart(stub::postCustomerMessage,
                new CustomerMessage(clientMessageId, text),
                UpdateOptions.<MessageAck>newBuilder().setWaitForStage(WorkflowUpdateStage.COMPLETED).build(),
                new WithStartWorkflowOperation<>(stub::run, new CaseStart(id, customerId, null))));
    }

    @Override
    public MessageAck fileEvidence(String customerId, String caseId, String evidenceId, String orderId, String itemId,
                                   String text) {
        return refusable(() -> workflow(caseId).fileEvidence(new EvidenceCommand(customerId, evidenceId, orderId,
                itemId, text)));
    }

    @Override
    public ActionUpdate confirm(String customerId, String caseId, String actionId, String bindingHash,
                                boolean accept) {
        return refusable(() -> workflow(caseId).confirmAction(new ConfirmCommand(customerId, actionId, bindingHash,
                accept)));
    }

    @Override
    public CaseControl repClaim(String caseId, String repId) {
        return refusable(() -> workflow(caseId).repClaim(new RepCommand(repId)));
    }

    @Override
    public MessageAck repReply(String caseId, String repId, String clientMessageId, String text) {
        return refusable(() -> workflow(caseId).repReply(new RepMessage(repId, clientMessageId, text)));
    }

    @Override
    public CaseControl repRelease(String caseId, String repId) {
        return refusable(() -> workflow(caseId).repRelease(new RepCommand(repId)));
    }

    @Override
    public ActionUpdate repDecide(String caseId, String repId, String actionId, boolean approve, String note) {
        return refusable(() -> workflow(caseId).repDecide(new RepDecision(repId, actionId, approve, note)));
    }

    @Override
    public CaseControl control(String caseId) {
        return workflow(caseId).control();
    }

    private CaseWorkflow workflow(String caseId) {
        return client.newWorkflowStub(CaseWorkflow.class, CaseWorkflow.workflowId(caseId));
    }

    /** A refusal from the workflow (type {@code Refused}) becomes {@link CaseCommandRefused} with its message. */
    private static <T> T refusable(Supplier<T> command) {
        try {
            return command.get();
        } catch (WorkflowException e) {
            for (Throwable t = e; t != null; t = t.getCause()) {
                if (t instanceof ApplicationFailure a && "Refused".equals(a.getType())) {
                    throw new CaseCommandRefused(a.getOriginalMessage(), e);
                }
            }
            throw e;
        }
    }
}
