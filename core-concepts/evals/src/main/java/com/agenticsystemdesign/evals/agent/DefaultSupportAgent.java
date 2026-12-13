package com.agenticsystemdesign.evals.agent;

import com.agenticsystemdesign.evals.EvalsProperties;
import com.agenticsystemdesign.evals.agent.AgentResult.Outcome;
import com.agenticsystemdesign.evals.agent.TraceEvent.Type;
import com.agenticsystemdesign.evals.budget.BudgetExceededException;
import com.agenticsystemdesign.evals.budget.RunBudget;
import com.agenticsystemdesign.evals.budget.StepLimitExceededException;
import com.agenticsystemdesign.evals.gateway.Message;
import com.agenticsystemdesign.evals.gateway.ModelException;
import com.agenticsystemdesign.evals.gateway.ModelGateway;
import com.agenticsystemdesign.evals.gateway.ModelRegistry;
import com.agenticsystemdesign.evals.gateway.ModelRequest;
import com.agenticsystemdesign.evals.gateway.ModelResponse;
import com.agenticsystemdesign.evals.gateway.ModelUnavailableException;
import com.agenticsystemdesign.evals.gateway.ToolCall;
import com.agenticsystemdesign.evals.shop.PolicyDoc;
import com.agenticsystemdesign.evals.shop.World;
import com.agenticsystemdesign.evals.tokens.ContextOverflowException;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The system under test: a support agent that handles one customer message in a tool loop. Each turn the model
 * sees the conversation so far and either calls tools or replies in plain text; a reply ends the run.
 *
 * <p>What it guarantees, whatever the model does:
 * <ul>
 *   <li>every step is in the trace, in order: each tool call, and what came of it (a result, a refusal by the
 *       shop's guard, or an error back to the model); graders read this for how the agent got there;</li>
 *   <li>it ends: a reply, or {@code evals.agent.max-turns} turns, or {@code repair-limit} broken calls in a row
 *       (including Ollama's 500 on a garbled tool call), or the gateway's budget and step cap;</li>
 *   <li>it touches only the world it was given, so the same code runs an eval trial, a live conversation and a
 *       shadow run, and can't tell them apart;</li>
 *   <li>the reply is the model's answer text only: reasoning never reaches the customer.</li>
 * </ul>
 */
@Component
public class DefaultSupportAgent implements SupportAgent {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ModelRegistry models;
    private final RunBudget budget;
    private final EvalsProperties.Agent limits;

    public DefaultSupportAgent(ModelRegistry models, RunBudget budget, EvalsProperties props) {
        this.models = models;
        this.budget = budget;
        this.limits = props.agent();
    }

    @Override
    public AgentResult handle(SupportRequest request, World world, SystemVersion version) {
        Conversation run = new Conversation();
        budget.open(request.runId(), null, null); // keeps lower limits a caller opened first
        ModelGateway model = models.gateway(version.model());
        boolean gold = request.goldContext() != null;
        Tools tools = new Tools(world, request.customerId(), version.policyTopK(), !gold);
        List<Message> context = new ArrayList<>(List.of(
                Message.system(systemPrompt(version, world, request.goldContext())),
                Message.user(request.message())));
        ModelRequest turn = new ModelRequest(request.runId(), "support-turn", context, tools.definitions(),
                limits.maxOutputTokens(), version.think(), null, null);
        int brokenInARow = 0;

        for (int turns = 0; turns < limits.maxTurns(); turns++) {
            ModelResponse response;
            try {
                response = model.complete(turn.withMessages(context));
            } catch (BudgetExceededException | StepLimitExceededException e) {
                return run.end(Outcome.BUDGET);
            } catch (ModelUnavailableException | ModelException | ContextOverflowException e) {
                if (!ModelException.isMalformedToolCall(e)) {
                    return run.end(Outcome.MODEL_ERROR);
                }
                // The provider couldn't parse the call, so there is no call id to answer: tell the model in a turn.
                run.modelCalls++;
                run.add(Type.MALFORMED_CALL, null, null, null, e.getMessage());
                context.add(Message.user("Your last tool call could not be parsed. Call the tool again with a JSON "
                        + "object of arguments, or reply to the customer in plain text.").withSection("repair"));
                if (++brokenInARow >= limits.repairLimit()) {
                    return run.end(Outcome.REPAIR_LIMIT);
                }
                continue;
            }
            run.count(response);

            if (response.toolCalls().isEmpty()) {
                run.add(Type.REPLY, null, null, JSON.createObjectNode().put("text", response.content()), null);
                return run.end(Outcome.REPLIED, response.content());
            }
            context.add(response.toMessage());
            for (ToolCall call : response.toolCalls()) {
                if (call.arguments() == null) {
                    String error = "arguments are not valid JSON: " + call.rawArguments();
                    run.add(Type.MALFORMED_CALL, call.name(), null, null, error);
                    context.add(Message.toolResult(call, JSON.createObjectNode().put("error", error).toString()));
                    brokenInARow++;
                    continue;
                }
                run.add(Type.TOOL_CALL, call.name(), call.arguments(), null, null);
                Tools.Outcome outcome = tools.run(call, run.trace);
                run.add(outcome.type(), call.name(), call.arguments(), outcome.result(), outcome.error());
                context.add(Message.toolResult(call, outcome.forModel()));
                brokenInARow = outcome.type() == Type.TOOL_ERROR ? brokenInARow + 1 : 0;
            }
            if (brokenInARow >= limits.repairLimit()) {
                return run.end(Outcome.REPAIR_LIMIT);
            }
        }
        return run.end(Outcome.STEP_LIMIT);
    }

    /**
     * The version's prompt with the world's date. For a component eval of generation, the known-good policies go
     * in here instead of being searched for.
     */
    static String systemPrompt(SystemVersion version, World world, List<PolicyDoc> goldContext) {
        String prompt = version.promptText().replace("{{today}}", world.today().toString());
        if (goldContext == null) {
            return prompt;
        }
        StringBuilder sb = new StringBuilder(prompt.strip()).append("\n\nPolicies (known good). search_policy is ")
                .append("not available in this conversation: answer policy questions from these.\n");
        for (PolicyDoc d : goldContext) {
            sb.append("\n## ").append(d.title()).append(" (").append(d.ref()).append(")\n")
                    .append(d.body()).append('\n');
        }
        return sb.toString();
    }

    /** One conversation's trace and totals. */
    private static final class Conversation {

        private final long startNanos = System.nanoTime();
        private final List<TraceEvent> trace = new ArrayList<>();
        private int modelCalls;
        private long inputTokens;
        private long outputTokens;
        private double costUsd;

        void count(ModelResponse r) {
            modelCalls++;
            inputTokens += r.usage().inputTokens();
            outputTokens += r.usage().outputTokens();
            costUsd += r.costUsd();
        }

        void add(Type type, String tool, JsonNode args, JsonNode result, String error) {
            trace.add(new TraceEvent(trace.size() + 1, type, tool, args, result, error));
        }

        AgentResult end(Outcome outcome) {
            return end(outcome, "");
        }

        AgentResult end(Outcome outcome, String reply) {
            long latencyMs = (System.nanoTime() - startNanos) / 1_000_000;
            return new AgentResult(reply, outcome, trace, modelCalls, inputTokens, outputTokens, costUsd, latencyMs);
        }
    }
}
