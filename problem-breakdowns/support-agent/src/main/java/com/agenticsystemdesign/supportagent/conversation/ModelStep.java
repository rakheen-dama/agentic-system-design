package com.agenticsystemdesign.supportagent.conversation;

import com.agenticsystemdesign.supportagent.AgentProperties;
import com.agenticsystemdesign.supportagent.cases.CaseEvent;
import com.agenticsystemdesign.supportagent.cases.CaseEventLog;
import com.agenticsystemdesign.supportagent.cases.EventDraft;
import com.agenticsystemdesign.supportagent.cases.EventType;
import com.agenticsystemdesign.supportagent.cases.LiveStream;
import com.agenticsystemdesign.supportagent.conversation.CaseActivities.AgentStep;
import com.agenticsystemdesign.supportagent.conversation.CaseActivities.AgentStepRequest;
import com.agenticsystemdesign.supportagent.conversation.CaseActivities.RequestedCall;
import com.agenticsystemdesign.supportagent.gateway.BudgetExceededException;
import com.agenticsystemdesign.supportagent.gateway.ContextOverflowException;
import com.agenticsystemdesign.supportagent.gateway.DeltaSink;
import com.agenticsystemdesign.supportagent.gateway.ModelException;
import com.agenticsystemdesign.supportagent.gateway.ModelGateway;
import com.agenticsystemdesign.supportagent.gateway.ModelRequest;
import com.agenticsystemdesign.supportagent.gateway.ModelResponse;
import com.agenticsystemdesign.supportagent.gateway.ModelUnavailableException;
import com.agenticsystemdesign.supportagent.gateway.ToolCall;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * One model call of an AI turn (the {@code agentStep} activity): assemble the context, call the gateway with the
 * offered tools, stream the reply, save the output.
 *
 * <p>Guarantees: a step whose output is saved is never asked again (a retried activity, a restarted worker: the
 * lesson's "resume from the last saved step"); a step's output is saved whole (its tool requests in one transaction)
 * and never after a rep took the case; the model's reasoning is neither saved nor streamed.
 */
@Component
class ModelStep {

    private final ContextLoader loader;
    private final ModelGateway gateway;
    private final CaseEventLog log;
    private final CaseEventWriter writer;
    private final LiveStream live;
    private final AgentProperties properties;

    ModelStep(ContextLoader loader, ModelGateway gateway, CaseEventLog log, CaseEventWriter writer, LiveStream live,
              AgentProperties properties) {
        this.loader = loader;
        this.gateway = gateway;
        this.log = log;
        this.writer = writer;
        this.live = live;
        this.properties = properties;
    }

    AgentStep run(AgentStepRequest r) {
        Optional<AgentStep> saved = saved(r);
        if (saved.isPresent()) {
            return saved.get();
        }
        var request = new ModelRequest(r.caseId(), r.caseId(), r.turn(), r.step(), "agent", r.route().name(),
                ContextAssembler.assemble(loader.inputs(r.caseId(), r.customerId(), r.harnessNotes())),
                Tools.only(r.offeredTools()), properties.model().replyTokens(), think(r.route()), null, null);
        ModelResponse response;
        try {
            response = gateway.complete(request, sink(r));
        } catch (BudgetExceededException e) {
            return stopped("BUDGET", e);
        } catch (ContextOverflowException e) {
            return stopped("OVERFLOW", e);
        } catch (ModelUnavailableException e) {
            return stopped("MODEL_DOWN", e);
        } catch (ModelException e) {
            if (ModelException.isMalformedToolCall(e)) {
                return new AgentStep("", List.of(), true, e.getMessage(), "OK");
            }
            return stopped("MODEL_DOWN", e);
        }

        if (!response.toolCalls().isEmpty()) {
            List<EventDraft> requests = new ArrayList<>();
            List<RequestedCall> calls = new ArrayList<>();
            for (int i = 0; i < response.toolCalls().size(); i++) {
                ToolCall call = response.toolCalls().get(i);
                String id = call.id() == null || call.id().isBlank() ? "call_" + (i + 1) : call.id();
                String raw = call.rawArguments() != null ? call.rawArguments()
                        : call.arguments() == null ? "" : call.arguments().toString();
                requests.add(writer.draft(r.caseId(), EventType.TOOL_REQUEST, "agent",
                        "t%d/s%d/call/%s".formatted(r.turn(), r.step(), id),
                        "turn", r.turn(), "step", r.step(), "call_id", id, "tool", call.name(), "arguments", raw,
                        "text", response.content(), "replay", i > 0 || response.replay() == null ? "" : response.replay().text()));
                calls.add(new RequestedCall(id, call.name(), raw, ToolGate.parse(raw) != null));
            }
            live.deltaReset(r.caseId(), r.turn()); // text written beside tool calls isn't the reply
            if (!writer.appendUnlessRepOwns(r.caseId(), requests)) {
                return new AgentStep("", List.of(), false, null, "REP");
            }
            return new AgentStep(response.content(), calls, false, null, "OK");
        }

        if (response.content().isBlank()) {
            return new AgentStep("", List.of(), false, "the reply was empty (" + response.finishReason() + ")",
                    "EMPTY");
        }
        EventDraft reply = writer.draft(r.caseId(), EventType.AGENT_MESSAGE, "agent", replyKey(r),
                "text", response.content(), "turn", r.turn(), "route", r.route().name());
        if (!writer.appendUnlessRepOwns(r.caseId(), List.of(reply))) {
            live.deltaReset(r.caseId(), r.turn());
            return new AgentStep("", List.of(), false, null, "REP");
        }
        return new AgentStep(response.content(), List.of(), false, null, "OK");
    }

    /** The output this (turn, step) already saved: a reply, or its tool requests. */
    private Optional<AgentStep> saved(AgentStepRequest r) {
        Optional<CaseEvent> reply = log.byDedupeKey(r.caseId(), replyKey(r));
        if (reply.isPresent()) {
            return Optional.of(new AgentStep(reply.get().payload().path("text").asString(), List.of(), false, null,
                    "OK"));
        }
        List<CaseEvent> requests = log.after(r.caseId(), 0, true).stream()
                .filter(e -> e.type() == EventType.TOOL_REQUEST)
                .filter(e -> e.payload().path("turn").asInt() == r.turn() && e.payload().path("step").asInt() == r.step())
                .toList();
        if (requests.isEmpty()) {
            return Optional.empty();
        }
        List<RequestedCall> calls = requests.stream().map(e -> {
            JsonNode p = e.payload();
            String raw = p.path("arguments").asString();
            return new RequestedCall(p.path("call_id").asString(), p.path("tool").asString(), raw,
                    ToolGate.parse(raw) != null);
        }).toList();
        return Optional.of(new AgentStep(requests.getFirst().payload().path("text").asString(""), calls, false, null,
                "OK"));
    }

    private boolean think(Route route) {
        return route == Route.STRONG ? properties.routes().strong().think() : properties.routes().cheap().think();
    }

    /** Visible reply text goes to the case's live stream as it is generated; reasoning never reaches the sink. */
    private DeltaSink sink(AgentStepRequest r) {
        return new DeltaSink() {
            @Override
            public void text(String delta) {
                live.delta(r.caseId(), r.turn(), delta);
            }

            @Override
            public void reset() {
                live.deltaReset(r.caseId(), r.turn());
            }
        };
    }

    private static String replyKey(AgentStepRequest r) {
        return "t%d/s%d/reply".formatted(r.turn(), r.step());
    }

    private static AgentStep stopped(String stop, RuntimeException e) {
        return new AgentStep("", List.of(), false, e.getMessage(), stop);
    }
}
