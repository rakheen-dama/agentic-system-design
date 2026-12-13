package com.agenticsystemdesign.supportagent.conversation;

import com.agenticsystemdesign.supportagent.conversation.CaseWorkflow.ActionUpdate;
import com.agenticsystemdesign.supportagent.conversation.CaseWorkflow.CaseControl;
import com.agenticsystemdesign.supportagent.conversation.CaseWorkflow.MessageAck;

/**
 * Port (WP2): the client side of the case workflow, for the controllers. Every write to a case goes through here to
 * the workflow (an Update), so the workflow stays the case's single writer. Callers have already checked who may act
 * on the case (the customer owns it; the principal is a rep).
 */
public interface CaseCommands {

    /**
     * A customer message. With no {@code caseId}, opens the customer's case for this first client message id (a retry
     * finds the same case) and starts its workflow: Update-with-start.
     */
    MessageAck postCustomerMessage(String customerId, String caseId, String clientMessageId, String text);

    /** Evidence for a claim: stored, and an {@code evidence.filed} event on the case. */
    MessageAck fileEvidence(String customerId, String caseId, String evidenceId, String orderId, String itemId,
                            String text);

    ActionUpdate confirm(String customerId, String caseId, String actionId, String bindingHash, boolean accept);

    CaseControl repClaim(String caseId, String repId);

    MessageAck repReply(String caseId, String repId, String clientMessageId, String text);

    CaseControl repRelease(String caseId, String repId);

    ActionUpdate repDecide(String caseId, String repId, String actionId, boolean approve, String note);

    CaseControl control(String caseId);
}
