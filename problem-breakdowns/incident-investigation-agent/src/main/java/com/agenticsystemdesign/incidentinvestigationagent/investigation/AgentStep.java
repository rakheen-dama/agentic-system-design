package com.agenticsystemdesign.incidentinvestigationagent.investigation;

import com.agenticsystemdesign.incidentinvestigationagent.AgentProperties;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.BudgetExceededException;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.BudgetLedger;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ContextOverflowException;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.Message;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ModelException;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ModelGateway;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ModelRequest;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ModelResponse;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ModelUnavailableException;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.Role;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ToolCall;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ToolDefinition;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.StepDecision;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.StepRequest;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.Stop;
import com.agenticsystemdesign.incidentinvestigationagent.temporal.Heartbeats;
import com.agenticsystemdesign.incidentinvestigationagent.tools.AuthorKind;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolCatalog;
import com.agenticsystemdesign.incidentinvestigationagent.trace.TraceLog;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * One model call of one author, for every loop (lead, subagent, verifier): load the author's turns, save the harness
 * notes as turns, compact if the view passed {@code compact-at}, call the gateway, save the reply as a turn before any
 * tool runs. Guarantee: a step is answered once. A retried activity whose reply was saved returns the saved reply
 * without calling the model again; one whose reply wasn't saved calls again under the same call key, so the gateway
 * charges the lost attempt's reservation.
 */
@Component
public class AgentStep {

    private final InvestigationRecords records;
    private final ModelGateway gateway;
    private final BudgetLedger budgets;
    private final ToolCatalog catalog;
    private final TraceLog trace;
    private final Compactor compactor;
    private final int replyTokens;
    private final Map<AuthorKind, String> prompts;

    AgentStep(InvestigationRecords records, ModelGateway gateway, BudgetLedger budgets, ToolCatalog catalog,
              TraceLog trace, AgentProperties properties) {
        this.records = records;
        this.gateway = gateway;
        this.budgets = budgets;
        this.catalog = catalog;
        this.trace = trace;
        this.compactor = new Compactor(properties.context().compactAt(), properties.context().compactTo());
        this.replyTokens = properties.context().replyTokens();
        this.prompts = Map.of(AuthorKind.LEAD, prompt("lead"), AuthorKind.SUBAGENT, prompt("subagent"),
                AuthorKind.VERIFIER, prompt("verifier"));
    }

    /** What the model is offered: the catalog's read tools for this kind, then the kind's control tools. */
    private List<ToolDefinition> tools(AuthorKind kind) {
        List<ToolDefinition> tools = new ArrayList<>(catalog.readTools(kind));
        tools.addAll(ControlTools.forKind(kind));
        return tools;
    }

    public StepDecision run(StepRequest r) {
        String inv = r.investigationId();
        String key = r.callKey();
        List<Turn> turns = records.turns(inv, r.author());
        Optional<Turn> answered = turns.stream()
                .filter(t -> key.equals(t.key()) && t.kind() == Message.Kind.ASSISTANT).findFirst();
        if (answered.isPresent()) {
            return decision(inv, answered.get().content(), answered.get().toolCalls());
        }
        if (!r.notes().isEmpty()) {
            records.appendOnce(inv, r.author(), key + "/notes",
                    r.notes().stream().map(n -> InvestigationRecords.draft(Message.Kind.USER, n)).toList());
            turns = records.turns(inv, r.author());
        }
        Role role = role(r.authorKind());
        List<ToolDefinition> tools = tools(r.authorKind());
        String system = prompts.get(r.authorKind());
        Map<Integer, String> headlines = records.headlines(inv);
        var compaction = compactor.compact(system, turns, headlines, records.findings(inv).stateRecord(),
                messages -> gateway.estimateInput(role, ModelRequest.of(key, messages, tools, replyTokens)));
        if (compaction.isPresent()) {
            var c = compaction.get();
            records.appendOnce(inv, r.author(), key + "/compaction", List.of(new Turn(0, Message.Kind.USER, null,
                    c.stateRecord(), null, null, null, null, c.maskThrough())));
            trace.record(inv, "compaction", Map.of("author", r.author(), "maskThrough", c.maskThrough(),
                    "tokensBefore", c.before(), "tokensAfter", c.after()));
            turns = records.turns(inv, r.author());
        }
        var request = ModelRequest.of(key, ContextAssembler.render(system, turns, headlines), tools, replyTokens);
        ModelResponse reply;
        try {
            reply = Heartbeats.beating(() -> gateway.call(role, inv, r.author(), request));
        } catch (BudgetExceededException e) {
            return stopped(inv, Stop.BUDGET, e);
        } catch (ContextOverflowException e) {
            return stopped(inv, Stop.CONTEXT, e);
        } catch (ModelUnavailableException e) {
            return stopped(inv, Stop.MODEL_DOWN, e);
        } catch (ModelException e) {
            if (ModelException.isMalformedToolCall(e)) {
                return stopped(inv, Stop.MALFORMED, e);
            }
            throw e;
        }
        records.appendOnce(inv, r.author(), key, List.of(new Turn(0, Message.Kind.ASSISTANT, null, reply.content(),
                reply.toolCalls(), null, null, null, null)));
        return decision(inv, reply.content(), reply.toolCalls());
    }

    private StepDecision decision(String inv, String text, List<ToolCall> calls) {
        Stop stop = (text == null || text.isBlank()) && calls.isEmpty() ? Stop.EMPTY : Stop.OK;
        return new StepDecision(text, calls, stop, null, budgetUsed(inv));
    }

    private StepDecision stopped(String inv, Stop stop, RuntimeException e) {
        return new StepDecision("", List.of(), stop, e.getMessage(), budgetUsed(inv));
    }

    private double budgetUsed(String inv) {
        return budgets.snapshot(inv).map(BudgetLedger.Snapshot::usedFraction).orElse(1.0);
    }

    static Role role(AuthorKind kind) {
        return switch (kind) {
            case LEAD -> Role.LEAD;
            case SUBAGENT -> Role.SUBAGENT;
            case VERIFIER -> Role.VERIFIER;
        };
    }

    /** {@code prompts/<name>.md}, as every role's system prompt is kept. */
    public static String prompt(String name) {
        try {
            return new ClassPathResource("prompts/" + name + ".md").getContentAsString(StandardCharsets.UTF_8).strip();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
