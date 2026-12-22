package com.agenticsystemdesign.humanintheloop.agent;

import com.agenticsystemdesign.humanintheloop.action.Performance;
import com.agenticsystemdesign.humanintheloop.action.TheatreActions;
import com.agenticsystemdesign.humanintheloop.box.DeskRecords;
import com.agenticsystemdesign.humanintheloop.desk.DeskRequest;
import com.agenticsystemdesign.humanintheloop.desk.DeskSteps;
import com.agenticsystemdesign.humanintheloop.desk.DeskWorkflowImpl;
import com.agenticsystemdesign.humanintheloop.desk.Turn;
import com.agenticsystemdesign.humanintheloop.gateway.AgentProperties;
import com.agenticsystemdesign.humanintheloop.gateway.Message;
import com.agenticsystemdesign.humanintheloop.gateway.ModelException;
import com.agenticsystemdesign.humanintheloop.gateway.ModelGateway;
import com.agenticsystemdesign.humanintheloop.gateway.ModelRequest;
import com.agenticsystemdesign.humanintheloop.gateway.ModelResponse;
import com.agenticsystemdesign.humanintheloop.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.humanintheloop.gateway.ToolCall;
import com.agenticsystemdesign.humanintheloop.run.LimitException;
import com.agenticsystemdesign.humanintheloop.run.Run;
import io.temporal.failure.ApplicationFailure;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * One model call. The model is shown what the tools are called and what they need; what comes back is text about an
 * action. Nothing in here can carry one out.
 */
@Component
public class AgentTurn implements DeskSteps.Agent {

    private static final int MAX_OUTPUT_TOKENS = 400;

    private final ModelGateway gateway;
    private final DeskRecords records;
    private final JsonMapper json;
    private final double budgetUsd;
    private final int maxSteps;

    /** Each turn gets its share of the run's caps, so that no turn can pass them and nothing has to be added up. */
    AgentTurn(ModelGateway gateway, DeskRecords records, JsonMapper json, AgentProperties agent) {
        this.gateway = gateway;
        this.records = records;
        this.json = json;
        this.budgetUsd = agent.budgetUsd() / DeskWorkflowImpl.MAX_TURNS;
        this.maxSteps = agent.maxSteps() / DeskWorkflowImpl.MAX_TURNS;
        if (maxSteps == 0) {
            throw new IllegalStateException("agent.max-steps must be at least " + DeskWorkflowImpl.MAX_TURNS);
        }
    }

    @Override
    public Turn next(DeskRequest request, int turn, List<Turn.Told> soFar) {
        Run run = new Run(request.runId(), budgetUsd, maxSteps);
        if (!soFar.isEmpty()) {
            run.record("TOLD", Map.of("results", soFar.getLast().results()));
        }
        try {
            return read(gateway.complete(run, new ModelRequest("agent", messages(request, soFar),
                    TheatreActions.definitions(), MAX_OUTPUT_TOKENS, false, null, 0.0)));
        } catch (ModelException e) {
            return switch (e.kind()) {
                case MALFORMED_TOOL_CALL -> Turn.error("your tool call could not be read, please write it again");
                case RETRYABLE, REJECTED -> Turn.stopped(e.getMessage());
                // This worker is going down, not the run: the next turn may be another worker's. Without the cause,
                // because Temporal keeps failures in the run's history, and the original one can name the model's URL.
                case CANCELLED -> throw ApplicationFailure.newNonRetryableFailure(e.getMessage(), e.kind().name());
            };
        } catch (LimitException e) {
            return Turn.stopped(e.getMessage());
        } finally {
            records.used(run, turn);
        }
    }

    private List<Message> messages(DeskRequest request, List<Turn.Told> soFar) {
        List<Message> messages = new ArrayList<>(List.of(
                Message.system(DeskPrompt.system(request.order(), Performance.MATINEE)), Message.user(request.message())));
        for (Turn.Told told : soFar) {
            List<ToolCall> calls = told.turn().calls().stream()
                    .map(c -> new ToolCall(c.id(), c.tool(), c.params() == null ? null
                            : json.readTree(c.arguments()), c.arguments())).toList();
            if (calls.isEmpty()) { // the turn couldn't be read, so there is no call to answer
                messages.add(Message.user(told.results().getFirst()));
                continue;
            }
            messages.add(Message.assistant("", calls));
            for (int i = 0; i < calls.size(); i++) {
                messages.add(Message.toolResult(calls.get(i), told.results().get(i)));
            }
        }
        return messages;
    }

    /** Text next to a tool call is dropped: only a turn without one is the reply. */
    private static Turn read(ModelResponse response) {
        if (!response.toolCalls().isEmpty()) {
            return Turn.of(response.toolCalls().stream().map(AgentTurn::read).toList());
        }
        return response.finishReason() == FinishReason.LENGTH
                ? Turn.stopped("the reply was cut off at its limit") // half a reply isn't one
                : Turn.reply(response.content().strip());
    }

    private static Turn.Call read(ToolCall call) {
        if (call.arguments() == null) {
            return new Turn.Call(call.id(), call.name(), call.rawArguments(), null, null,
                    "the arguments are not a JSON object");
        }
        Map<String, String> params = new LinkedHashMap<>();
        String error = null;
        for (Map.Entry<String, JsonNode> argument : call.arguments().properties()) {
            JsonNode value = argument.getValue();
            if (value.isString() || value.isNumber()) {
                params.put(argument.getKey(), value.asString());
            } else {
                error = argument.getKey() + " must be a text or a number";
            }
        }
        String why = params.remove(TheatreActions.WHY);
        return new Turn.Call(call.id(), call.name(), call.rawArguments(), params, why, error);
    }
}
