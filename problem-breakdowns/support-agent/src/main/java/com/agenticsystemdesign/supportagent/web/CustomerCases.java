package com.agenticsystemdesign.supportagent.web;

import com.agenticsystemdesign.supportagent.cases.CaseEventLog;
import com.agenticsystemdesign.supportagent.cases.CaseRef;
import com.agenticsystemdesign.supportagent.cases.CaseStore;
import com.agenticsystemdesign.supportagent.cases.CaseStreams;
import com.agenticsystemdesign.supportagent.cases.EventView;
import com.agenticsystemdesign.supportagent.commerce.CommerceClient;
import com.agenticsystemdesign.supportagent.conversation.CaseCommands;
import com.agenticsystemdesign.supportagent.conversation.CaseWorkflow.ActionUpdate;
import com.agenticsystemdesign.supportagent.conversation.CaseWorkflow.MessageAck;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.security.Principal;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * The customer's endpoints (role CUSTOMER). Component 1's guarantee at the HTTP edge: <b>every case read and write is
 * scoped to the principal</b>. The customer id is the token's subject, never a field of the request; a case id from
 * the request is looked up with {@link CaseStore#findOwned}, so another customer's case is a 404, exactly like a case
 * that doesn't exist. Writes go to {@link CaseCommands} (the case workflow, the case's single writer).
 */
@RestController
class CustomerCases {

    /** No customer field: whoever sends one is ignored; the token says who is writing. */
    record NewMessage(String caseId, String clientMessageId, String text) { }

    record NewEvidence(String evidenceId, String orderId, String itemId, String text) { }

    record Confirmation(String bindingHash) { }

    record CaseDetail(@JsonProperty("case") CaseRef caseRef, List<EventView> events) { }

    private final CaseStore cases;
    private final CaseEventLog events;
    private final CaseStreams streams;
    private final CaseCommands commands;
    private final CommerceClient commerce;

    CustomerCases(CaseStore cases, CaseEventLog events, CaseStreams streams, CaseCommands commands,
                  CommerceClient commerce) {
        this.cases = cases;
        this.events = events;
        this.streams = streams;
        this.commands = commands;
        this.commerce = commerce;
    }

    /** A message: to the named case (which must be the customer's), or the first of a new case. */
    @PostMapping("/messages")
    @ResponseStatus(HttpStatus.ACCEPTED)
    MessageAck post(Principal me, @RequestBody NewMessage message) {
        String clientMessageId = Fields.required(message.clientMessageId(), "client_message_id", Fields.MAX_ID);
        String text = Fields.required(message.text(), "text", Fields.MAX_MESSAGE);
        String caseId = message.caseId() == null ? null : owned(message.caseId(), me).caseId();
        return commands.postCustomerMessage(me.getName(), caseId, clientMessageId, text);
    }

    @GetMapping("/cases")
    List<CaseRef> list(Principal me) {
        return cases.recentFor(me.getName(), 20);
    }

    @GetMapping("/cases/{caseId}")
    CaseDetail read(Principal me, @PathVariable String caseId) {
        CaseRef caseRef = owned(caseId, me);
        return new CaseDetail(caseRef, events.after(caseId, 0, false).stream().map(EventView::of).toList());
    }

    /** The case's events as SSE; resumes after {@code Last-Event-ID} (or {@code ?after=}). Customer events only. */
    @GetMapping(path = "/cases/{caseId}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter stream(Principal me, @PathVariable String caseId,
                      @RequestHeader(name = "Last-Event-ID", required = false) Long lastEventId,
                      @RequestParam(required = false) Long after) {
        owned(caseId, me);
        return streams.open(caseId, Fields.resumeAfter(lastEventId, after), false, Fields.expiry(me));
    }

    /** Evidence for a claim about one of the customer's own order lines. */
    @PostMapping("/cases/{caseId}/evidence")
    @ResponseStatus(HttpStatus.ACCEPTED)
    MessageAck evidence(Principal me, @PathVariable String caseId, @RequestBody NewEvidence evidence) {
        owned(caseId, me);
        String orderId = Fields.required(evidence.orderId(), "order_id", Fields.MAX_ID);
        String itemId = Fields.required(evidence.itemId(), "item_id", Fields.MAX_ID);
        String text = Fields.required(evidence.text(), "text", Fields.MAX_EVIDENCE);
        commerce.order(orderId).filter(o -> o.customerId().equals(me.getName())).flatMap(o -> o.line(itemId))
                .orElseThrow(() -> new NoSuchElementException("no item " + itemId + " on your order " + orderId));
        // Scoped to the case (and so to the customer): a client's id can't collide with another customer's.
        String evidenceId = caseId + "/" + (evidence.evidenceId() != null
                ? Fields.required(evidence.evidenceId(), "evidence_id", Fields.MAX_ID)
                : "E-" + UUID.randomUUID().toString().substring(0, 8));
        return commands.fileEvidence(me.getName(), caseId, evidenceId, orderId, itemId, text);
    }

    /** The customer confirms a refund card; the binding hash must be the one the card showed. */
    @PostMapping("/cases/{caseId}/actions/{actionId}/confirm")
    ActionUpdate confirm(Principal me, @PathVariable String caseId, @PathVariable String actionId,
                         @RequestBody Confirmation confirmation) {
        owned(caseId, me);
        String hash = Fields.required(confirmation.bindingHash(), "binding_hash", Fields.MAX_ID);
        return commands.confirm(me.getName(), caseId, actionId, hash, true);
    }

    @PostMapping("/cases/{caseId}/actions/{actionId}/decline")
    ActionUpdate decline(Principal me, @PathVariable String caseId, @PathVariable String actionId,
                         @RequestBody(required = false) Confirmation confirmation) {
        owned(caseId, me);
        return commands.confirm(me.getName(), caseId, actionId,
                confirmation == null ? null : confirmation.bindingHash(), false);
    }

    private CaseRef owned(String caseId, Principal me) {
        return cases.findOwned(caseId, me.getName()).orElseThrow(() -> new NoSuchElementException("no case " + caseId));
    }
}
