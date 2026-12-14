package com.agenticsystemdesign.supportagent.web;

import com.agenticsystemdesign.supportagent.cases.CaseEventLog;
import com.agenticsystemdesign.supportagent.cases.CaseRef;
import com.agenticsystemdesign.supportagent.cases.CaseStore;
import com.agenticsystemdesign.supportagent.cases.CaseStreams;
import com.agenticsystemdesign.supportagent.cases.EventView;
import com.agenticsystemdesign.supportagent.conversation.CaseCommands;
import com.agenticsystemdesign.supportagent.conversation.CaseWorkflow.ActionUpdate;
import com.agenticsystemdesign.supportagent.conversation.CaseWorkflow.CaseControl;
import com.agenticsystemdesign.supportagent.conversation.CaseWorkflow.MessageAck;
import com.agenticsystemdesign.supportagent.handoff.QueueStatus;
import com.agenticsystemdesign.supportagent.handoff.SupportPlatform;
import com.agenticsystemdesign.supportagent.handoff.Ticket;
import com.agenticsystemdesign.supportagent.resolution.ActionView;
import com.agenticsystemdesign.supportagent.resolution.Resolution;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.security.Principal;
import java.util.List;
import java.util.NoSuchElementException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * The rep console's endpoints (role REP; the rep id is the token's subject). A rep reads everything on a case, internal
 * events and live action status included, and acts on it only through {@link CaseCommands}: claiming a case is an
 * Update to its workflow, which stops AI turns and AI actions from then on (component 13).
 */
@RestController
@RequestMapping("/rep")
class RepConsole {

    record RepMessage(String clientMessageId, String text) { }

    record Decision(String note) { }

    record RepCaseDetail(@JsonProperty("case") CaseRef caseRef, List<EventView> events, List<ActionView> actions,
                         QueueStatus ticket) { }

    private final CaseStore cases;
    private final CaseEventLog events;
    private final CaseStreams streams;
    private final CaseCommands commands;
    private final Resolution resolution;
    private final SupportPlatform platform;

    RepConsole(CaseStore cases, CaseEventLog events, CaseStreams streams, CaseCommands commands,
               Resolution resolution, SupportPlatform platform) {
        this.cases = cases;
        this.events = events;
        this.streams = streams;
        this.commands = commands;
        this.resolution = resolution;
        this.platform = platform;
    }

    @GetMapping("/queue")
    List<Ticket> queue() {
        return platform.queue();
    }

    @GetMapping("/cases/{caseId}")
    RepCaseDetail read(@PathVariable String caseId) {
        CaseRef caseRef = existing(caseId);
        return new RepCaseDetail(caseRef, events.after(caseId, 0, true).stream().map(EventView::of).toList(),
                resolution.forCase(caseId), platform.status(caseId).orElse(null));
    }

    /** Everything on the case as SSE, tool calls and results included; resumes after {@code Last-Event-ID}. */
    @GetMapping(path = "/cases/{caseId}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter stream(java.security.Principal me, @PathVariable String caseId,
                      @RequestHeader(name = "Last-Event-ID", required = false) Long lastEventId,
                      @RequestParam(required = false) Long after) {
        existing(caseId);
        return streams.open(caseId, Fields.resumeAfter(lastEventId, after), true, Fields.expiry(me));
    }

    @PostMapping("/cases/{caseId}/claim")
    CaseControl claim(Principal rep, @PathVariable String caseId) {
        existing(caseId);
        return commands.repClaim(caseId, rep.getName());
    }

    @PostMapping("/cases/{caseId}/release")
    CaseControl release(Principal rep, @PathVariable String caseId) {
        existing(caseId);
        return commands.repRelease(caseId, rep.getName());
    }

    @PostMapping("/cases/{caseId}/messages")
    @ResponseStatus(HttpStatus.ACCEPTED)
    MessageAck reply(Principal rep, @PathVariable String caseId, @RequestBody RepMessage message) {
        existing(caseId);
        return commands.repReply(caseId, rep.getName(),
                Fields.required(message.clientMessageId(), "client_message_id", Fields.MAX_ID),
                Fields.required(message.text(), "text", Fields.MAX_MESSAGE));
    }

    @PostMapping("/cases/{caseId}/actions/{actionId}/approve")
    ActionUpdate approve(Principal rep, @PathVariable String caseId, @PathVariable String actionId,
                         @RequestBody(required = false) Decision decision) {
        existing(caseId);
        return commands.repDecide(caseId, rep.getName(), actionId, true, note(decision));
    }

    @PostMapping("/cases/{caseId}/actions/{actionId}/reject")
    ActionUpdate reject(Principal rep, @PathVariable String caseId, @PathVariable String actionId,
                        @RequestBody(required = false) Decision decision) {
        existing(caseId);
        return commands.repDecide(caseId, rep.getName(), actionId, false, note(decision));
    }

    private CaseRef existing(String caseId) {
        return cases.find(caseId).orElseThrow(() -> new NoSuchElementException("no case " + caseId));
    }

    private static String note(Decision decision) {
        return decision == null || decision.note() == null ? null
                : Fields.required(decision.note(), "note", Fields.MAX_MESSAGE);
    }
}
