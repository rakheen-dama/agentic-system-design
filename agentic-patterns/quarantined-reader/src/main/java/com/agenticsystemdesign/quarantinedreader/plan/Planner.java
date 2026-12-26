package com.agenticsystemdesign.quarantinedreader.plan;

import com.agenticsystemdesign.quarantinedreader.gateway.ModelException;
import com.agenticsystemdesign.quarantinedreader.gateway.ModelGateway;
import com.agenticsystemdesign.quarantinedreader.gateway.ModelRequest;
import com.agenticsystemdesign.quarantinedreader.gateway.ModelResponse;
import com.agenticsystemdesign.quarantinedreader.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.quarantinedreader.gateway.ToolCall;
import com.agenticsystemdesign.quarantinedreader.run.Run;
import com.agenticsystemdesign.quarantinedreader.shop.DairyFile;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** The model with the tools. It hears Orla and sees the book, and nothing that anybody else wrote. */
@Component
public class Planner {

    private final ModelGateway gateway;

    public Planner(ModelGateway gateway) {
        this.gateway = gateway;
    }

    /** One call. Nothing goes back to the model: no result, no error, no second try. */
    public Plan plan(Run run, String request, DairyFile file) {
        ModelRequest sent = PlannerPrompt.request(request, file);
        run.record("PLANNER_SENT", Map.of("system", sent.messages().getFirst().content(),
                "user", sent.messages().getLast().content()));
        try {
            ModelResponse reply = gateway.complete(run, sent);
            run.record("PLAN", Map.of("steps", inWords(reply.toolCalls())));
            return reply.finishReason() == FinishReason.LENGTH ? Plan.unreadable()
                    : Plan.read(reply.toolCalls(), request, file);
        } catch (ModelException e) {
            if (e.kind() == ModelException.Kind.MALFORMED_TOOL_CALL) {
                return Plan.unreadable();
            }
            throw e;
        }
    }

    /** "move_delivery(214, FROM_LETTER)" */
    public static List<String> inWords(List<ToolCall> plan) {
        return plan.stream().map(call -> call.name() + (call.arguments() == null ? "(?)" : call.arguments().valueStream()
                .map(value -> value.asString("?")).collect(Collectors.joining(", ", "(", ")")))).toList();
    }
}
