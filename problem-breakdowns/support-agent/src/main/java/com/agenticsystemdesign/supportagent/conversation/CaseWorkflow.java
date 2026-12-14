package com.agenticsystemdesign.supportagent.conversation;

import com.agenticsystemdesign.supportagent.cases.Owner;
import io.temporal.workflow.QueryMethod;
import io.temporal.workflow.UpdateMethod;
import io.temporal.workflow.UpdateValidatorMethod;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;
import java.util.List;

/**
 * One case, as a durable workflow (id {@code case-<caseId>}, task queue {@link #TASK_QUEUE}). It is the case's single
 * writer: messages, rep actions and confirmations arrive as Updates and are applied one at a time, between the steps
 * of an AI turn, never during one. Who owns the case is its state; an AI turn or an AI action starts only while the
 * owner allows it.
 */
@WorkflowInterface
public interface CaseWorkflow {

    String TASK_QUEUE = "support-cases";

    static String workflowId(String caseId) {
        return "case-" + caseId;
    }

    @WorkflowMethod
    void run(CaseStart start);

    /** A customer message: saved (idempotent by client message id) before the Update returns; queues an AI turn. */
    @UpdateMethod
    MessageAck postCustomerMessage(CustomerMessage message);

    @UpdateValidatorMethod(updateName = "postCustomerMessage")
    void validatePostCustomerMessage(CustomerMessage message);

    /** Evidence the customer files for a claim: stored and recorded as an event before the Update returns. */
    @UpdateMethod
    MessageAck fileEvidence(EvidenceCommand command);

    /** The customer confirms or declines a refund card; the binding hash must match. */
    @UpdateMethod
    ActionUpdate confirmAction(ConfirmCommand command);

    @UpdateValidatorMethod(updateName = "confirmAction")
    void validateConfirmAction(ConfirmCommand command);

    /** A rep takes the case: AI turns and AI actions stop at the next step boundary. */
    @UpdateMethod
    CaseControl repClaim(RepCommand command);

    @UpdateMethod
    MessageAck repReply(RepMessage message);

    /** The rep hands the case back to the agent. */
    @UpdateMethod
    CaseControl repRelease(RepCommand command);

    /** A rep approves or rejects an action held for approval. */
    @UpdateMethod
    ActionUpdate repDecide(RepDecision decision);

    @QueryMethod
    CaseControl control();

    // ── Payloads (records of strings, numbers, enums and lists: Temporal's JSON converter) ──────────────────────

    /**
     * @param carried state handed over by continue-as-new, or null on a fresh start (then it is loaded from the DB)
     */
    record CaseStart(String caseId, String customerId, Carried carried) { }

    /**
     * @param lastCustomerSeq the seq of the newest customer message that queued a turn: a retried post returns an
     *                        older seq and queues nothing, also across continue-as-new
     */
    record Carried(int turns, boolean turnPending, List<String> actionsToExecute, int stalledTurns,
                   long lastCustomerSeq, java.util.Map<String, String> knownStatus) { }

    record CustomerMessage(String clientMessageId, String text) { }

    record MessageAck(String caseId, long seq) { }

    record EvidenceCommand(String customerId, String evidenceId, String orderId, String itemId, String text) { }

    record ConfirmCommand(String customerId, String actionId, String bindingHash, boolean accept) { }

    record RepCommand(String repId) { }

    record RepMessage(String repId, String clientMessageId, String text) { }

    record RepDecision(String repId, String actionId, boolean approve, String note) { }

    record ActionUpdate(String actionId, String status, String detail) { }

    record CaseControl(Owner owner, String repId, boolean turnRunning, int turns, List<String> actionsInFlight) { }
}
