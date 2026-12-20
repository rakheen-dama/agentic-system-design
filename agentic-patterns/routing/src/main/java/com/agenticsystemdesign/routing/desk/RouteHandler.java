package com.agenticsystemdesign.routing.desk;

import com.agenticsystemdesign.routing.gateway.Message;
import com.agenticsystemdesign.routing.gateway.ModelException;
import com.agenticsystemdesign.routing.gateway.ModelGateway;
import com.agenticsystemdesign.routing.gateway.ModelRequest;
import com.agenticsystemdesign.routing.gateway.ModelResponse;
import com.agenticsystemdesign.routing.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.routing.gateway.ToolCall;
import com.agenticsystemdesign.routing.route.Route;
import com.agenticsystemdesign.routing.route.Tool;
import com.agenticsystemdesign.routing.run.LimitException;
import com.agenticsystemdesign.routing.run.Run;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * The small loop that works for one route: its prompt, its facts, its tools, its model settings and nothing else. It
 * can't notice that a message was meant for another route, because it never sees the others. That is the price of
 * specialising, and the reason the router has to notice it first.
 */
@Component
public class RouteHandler {

    /** Unknown tools and unreadable arguments in one run. A small model gets a chance to correct itself, not many. */
    private static final int MAX_TOOL_ERRORS = 3;

    private final ModelGateway gateway;

    public RouteHandler(ModelGateway gateway) {
        this.gateway = gateway;
    }

    /** @param changes what the tools did, also when the handler was stopped halfway */
    public record Handled(boolean stopped, String text, List<String> changes) { }

    public Handled handle(Run run, String member, String message, Route route) {
        run.record("HANDLE", Map.of("route", route.id(), "tools", route.tools().stream().map(Tool::name).toList()));
        List<Message> messages = new ArrayList<>(List.of(
                Message.system(route.instructions() + route.facts().apply(member)), Message.user(message)));
        List<String> changes = new ArrayList<>();
        int errors = 0;
        try {
            while (errors < MAX_TOOL_ERRORS) {
                try {
                    ModelResponse reply = gateway.complete(run, request(route, messages));
                    if (reply.finishReason() == FinishReason.LENGTH) {
                        break; // half an answer isn't one
                    }
                    if (reply.toolCalls().isEmpty()) {
                        return new Handled(false, reply.content().isBlank()
                                ? sorry("I have no answer to that", changes) : reply.content(), changes);
                    }
                    messages.add(reply.toMessage());
                    for (ToolCall call : reply.toolCalls()) {
                        if (errors < MAX_TOOL_ERRORS && !useTool(run, member, route, call, messages, changes)) {
                            errors++;
                        }
                    }
                } catch (ModelException e) {
                    if (e.kind() != ModelException.Kind.MALFORMED_TOOL_CALL) {
                        throw e;
                    }
                    errors++;
                    messages.add(Message.user("Your tool call could not be read. Please write it again."));
                }
            }
        } catch (ModelException | LimitException e) {
            // Stopped, as after too many tool errors or a reply cut off at its limit. The run's trace has the reason.
        }
        return new Handled(true, sorry("I couldn't finish this", changes), changes);
    }

    /** Our own words, for when the model has none. They never hide what was already done. */
    private static String sorry(String what, List<String> changes) {
        return "Sorry, " + what + (changes.isEmpty() ? "" : ", but I have " + String.join(" and ", changes))
                + ". Please ask at the front desk.";
    }

    private static ModelRequest request(Route route, List<Message> messages) {
        return new ModelRequest("handler", messages, route.tools().stream().map(Tool::definition).toList(),
                route.maxOutputTokens(), route.think(), null, null);
    }

    /** Runs one tool call, or tells the model what was wrong with it. Returns false for an error. */
    private static boolean useTool(Run run, String member, Route route, ToolCall call, List<Message> messages,
                                   List<String> changes) {
        try {
            Tool.Result result = run(member, route, call);
            if (result.change() != null) {
                changes.add(result.change());
            }
            run.record("TOOL", Map.of("name", call.name(), "ok", true, "result", result.content()));
            messages.add(Message.toolResult(call, result.content()));
            return true;
        } catch (IllegalArgumentException e) {
            run.record("TOOL", Map.of("name", call.name(), "ok", false, "result", e.getMessage()));
            messages.add(Message.toolResult(call, "Error: " + e.getMessage()));
            return false;
        }
    }

    /** The name is looked up in this route's own tools. There is no wider list that a wrong name could reach. */
    private static Tool.Result run(String member, Route route, ToolCall call) {
        Tool tool = route.tools().stream().filter(t -> t.name().equals(call.name())).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("there is no tool named " + call.name()));
        requireValid(call, tool.definition().parameters());
        return tool.action().run(member, call.arguments());
    }

    /** The tools here take text only, so this checks just that: every required one is there, and from its list. */
    private static void requireValid(ToolCall call, JsonNode schema) {
        if (call.arguments() == null) {
            throw new IllegalArgumentException("the arguments are not a JSON object: " + call.rawArguments());
        }
        for (JsonNode required : schema.path("required")) {
            String name = required.asString();
            String value = call.arguments().path(name).asString("");
            JsonNode allowed = schema.path("properties").path(name).path("enum");
            if (value.isBlank()) {
                throw new IllegalArgumentException(name + " is missing");
            }
            if (allowed.isArray() && allowed.valueStream().noneMatch(v -> v.asString().equals(value))) {
                throw new IllegalArgumentException(name + " must be one of " + allowed);
            }
        }
    }
}
