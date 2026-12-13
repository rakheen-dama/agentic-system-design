package com.agenticsystemdesign.supportagent.support.fakes;

import com.agenticsystemdesign.supportagent.cases.CaseEvent;
import com.agenticsystemdesign.supportagent.cases.CaseEventLog;
import com.agenticsystemdesign.supportagent.cases.CaseRef;
import com.agenticsystemdesign.supportagent.cases.CaseStore;
import com.agenticsystemdesign.supportagent.cases.EventDraft;
import com.agenticsystemdesign.supportagent.cases.EventType;
import com.agenticsystemdesign.supportagent.cases.EvidenceStore;
import com.agenticsystemdesign.supportagent.cases.Owner;
import com.agenticsystemdesign.supportagent.conversation.CaseCommands;
import com.agenticsystemdesign.supportagent.conversation.CaseWorkflow.ActionUpdate;
import com.agenticsystemdesign.supportagent.conversation.CaseWorkflow.CaseControl;
import com.agenticsystemdesign.supportagent.conversation.CaseWorkflow.MessageAck;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.json.JsonMapper;

/**
 * Test-only stand-in until WP-C/WP-A are integrated: appends the events a command would produce straight to the log,
 * with no workflow and no AI turn. Enough for the web tests (identity, case access, SSE resume).
 */
public class FakeCaseCommands implements CaseCommands {

    private final CaseStore cases;
    private final CaseEventLog log;
    private final EvidenceStore evidence;
    private final JsonMapper json;

    public FakeCaseCommands(CaseStore cases, CaseEventLog log, EvidenceStore evidence, JsonMapper json) {
        this.cases = cases;
        this.log = log;
        this.evidence = evidence;
        this.json = json;
    }

    @Override
    public MessageAck postCustomerMessage(String customerId, String caseId, String clientMessageId, String text) {
        String id = caseId != null ? caseId : cases.openOrFind(customerId, clientMessageId).caseId();
        return ack(append(id, EventType.CUSTOMER_MESSAGE, "customer:" + customerId, "msg/" + clientMessageId,
                Map.of("text", text, "client_message_id", clientMessageId)));
    }

    @Override
    public MessageAck fileEvidence(String customerId, String caseId, String evidenceId, String orderId, String itemId,
                                   String text) {
        evidence.file(evidenceId, caseId, customerId, orderId, itemId, text);
        return ack(append(caseId, EventType.EVIDENCE_FILED, "customer:" + customerId, "evidence/" + evidenceId,
                Map.of("evidence_id", evidenceId, "order_id", orderId, "item_id", itemId, "text", text)));
    }

    @Override
    public ActionUpdate confirm(String customerId, String caseId, String actionId, String bindingHash,
                                boolean accept) {
        return new ActionUpdate(actionId, accept ? "SUBMITTING" : "DECLINED", "fake");
    }

    @Override
    public CaseControl repClaim(String caseId, String repId) {
        cases.setOwner(caseId, Owner.REP, repId);
        append(caseId, EventType.OWNER_CHANGED, "rep:" + repId, "owner/claim/" + repId,
                Map.of("owner", "REP", "rep_id", repId));
        return control(caseId);
    }

    @Override
    public MessageAck repReply(String caseId, String repId, String clientMessageId, String text) {
        return ack(append(caseId, EventType.REP_MESSAGE, "rep:" + repId, "rep-msg/" + clientMessageId,
                Map.of("text", text, "rep_id", repId)));
    }

    @Override
    public CaseControl repRelease(String caseId, String repId) {
        cases.setOwner(caseId, Owner.AI, null);
        return control(caseId);
    }

    @Override
    public ActionUpdate repDecide(String caseId, String repId, String actionId, boolean approve, String note) {
        return new ActionUpdate(actionId, approve ? "SUBMITTING" : "REJECTED", note);
    }

    @Override
    public CaseControl control(String caseId) {
        CaseRef ref = cases.find(caseId).orElseThrow();
        return new CaseControl(ref.owner(), ref.repId(), false, 0, List.of());
    }

    private CaseEvent append(String caseId, EventType type, String author, String key, Map<String, String> payload) {
        return log.append(new EventDraft(caseId, type, author, key, json.valueToTree(payload)));
    }

    private static MessageAck ack(CaseEvent event) {
        return new MessageAck(event.caseId(), event.seq());
    }
}
