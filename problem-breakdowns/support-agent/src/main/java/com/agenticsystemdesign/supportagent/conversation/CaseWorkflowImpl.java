package com.agenticsystemdesign.supportagent.conversation;

/** WP2 writes the case workflow. Placeholder so the worker wiring compiles. */
public class CaseWorkflowImpl implements CaseWorkflow {

    @Override
    public void run(CaseStart start) {
        throw new UnsupportedOperationException("WP2");
    }

    @Override
    public MessageAck postCustomerMessage(CustomerMessage message) {
        throw new UnsupportedOperationException("WP2");
    }

    @Override
    public void validatePostCustomerMessage(CustomerMessage message) {
    }

    @Override
    public MessageAck fileEvidence(EvidenceCommand command) {
        throw new UnsupportedOperationException("WP2");
    }

    @Override
    public ActionUpdate confirmAction(ConfirmCommand command) {
        throw new UnsupportedOperationException("WP2");
    }

    @Override
    public void validateConfirmAction(ConfirmCommand command) {
    }

    @Override
    public CaseControl repClaim(RepCommand command) {
        throw new UnsupportedOperationException("WP2");
    }

    @Override
    public MessageAck repReply(RepMessage message) {
        throw new UnsupportedOperationException("WP2");
    }

    @Override
    public CaseControl repRelease(RepCommand command) {
        throw new UnsupportedOperationException("WP2");
    }

    @Override
    public ActionUpdate repDecide(RepDecision decision) {
        throw new UnsupportedOperationException("WP2");
    }

    @Override
    public CaseControl control() {
        throw new UnsupportedOperationException("WP2");
    }
}
