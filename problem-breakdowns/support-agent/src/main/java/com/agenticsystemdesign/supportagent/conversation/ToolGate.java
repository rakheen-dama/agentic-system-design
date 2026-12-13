package com.agenticsystemdesign.supportagent.conversation;

import com.agenticsystemdesign.supportagent.cases.Owner;
import com.agenticsystemdesign.supportagent.conversation.CaseActivities.RequestedCall;
import com.agenticsystemdesign.supportagent.gateway.ToolDefinition;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Which tools a step may use, and whether one call may run. Pure: the workflow asks it before every step and every
 * call.
 *
 * <p>Guarantee: deny by default. A tool runs only if it is in the catalog, was offered on this step (the route and who
 * owns the case decide that, never the model), and its arguments are a JSON object that matches the tool's schema. The
 * cheap route and a queued case are never offered a write tool, so a router mistake can't move money: the worst it can
 * do is send an ordinary question to the strong route.
 */
public final class ToolGate {

    public static final String OK = "OK";
    public static final String ERROR = "ERROR";
    public static final String REFUSED = "REFUSED";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private ToolGate() {
    }

    /** The verdict on one call. {@code reason} is written for the model, so it can fix the call. */
    public record Verdict(String status, String reason) {

        public boolean allowed() {
            return OK.equals(status);
        }
    }

    /**
     * The tools offered on a step. REP: none (no AI step runs). QUEUED: read-only, the case is already waiting for a
     * person. CHEAP: read-only plus handoff. STRONG: everything.
     */
    public static List<String> offered(Route route, Owner owner) {
        if (owner == Owner.REP) {
            return List.of();
        }
        if (owner == Owner.QUEUED) {
            return List.of(Tools.SEARCH_POLICY, Tools.GET_ORDER);
        }
        if (route == Route.CHEAP) {
            return List.of(Tools.SEARCH_POLICY, Tools.GET_ORDER, Tools.HANDOFF);
        }
        return Tools.all().stream().map(ToolDefinition::name).toList();
    }

    public static Verdict check(RequestedCall call, List<String> offered) {
        var tool = Tools.find(call.name());
        if (tool.isEmpty()) {
            return new Verdict(ERROR, "There is no tool named '%s'. Use one of: %s."
                    .formatted(call.name(), String.join(", ", offered)));
        }
        if (!offered.contains(call.name())) {
            return new Verdict(REFUSED, "'%s' is not available here. You may use: %s."
                    .formatted(call.name(), String.join(", ", offered)));
        }
        JsonNode args = parse(call.argumentsJson());
        if (args == null) {
            return new Verdict(ERROR, "The arguments for '%s' are not a JSON object: %s"
                    .formatted(call.name(), call.argumentsJson()));
        }
        List<String> problems = problems(tool.get().parameters(), args);
        if (!problems.isEmpty()) {
            return new Verdict(ERROR, "Fix the arguments for '%s': %s.".formatted(call.name(),
                    String.join("; ", problems)));
        }
        return new Verdict(OK, "");
    }

    /** The arguments as a JSON object, or null if they aren't one. */
    public static JsonNode parse(String argumentsJson) {
        if (argumentsJson == null || argumentsJson.isBlank()) {
            return null;
        }
        try {
            JsonNode node = JSON.readTree(argumentsJson);
            return node != null && node.isObject() ? node : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Required fields present and non-blank; every given field a string, and one of its enum values if it has some. */
    private static List<String> problems(JsonNode schema, JsonNode args) {
        List<String> problems = new ArrayList<>();
        for (JsonNode required : schema.path("required")) {
            JsonNode value = args.get(required.asString());
            if (value == null || value.isNull() || (value.isString() && value.asString().isBlank())) {
                problems.add("'" + required.asString() + "' is required");
            }
        }
        for (var property : schema.path("properties").properties()) {
            JsonNode value = args.get(property.getKey());
            if (value == null || value.isNull()) {
                continue;
            }
            if (!value.isString()) {
                problems.add("'" + property.getKey() + "' must be a string");
                continue;
            }
            JsonNode allowed = property.getValue().path("enum");
            if (allowed.isArray() && allowed.valueStream().noneMatch(v -> v.asString().equals(value.asString()))) {
                List<String> names = allowed.valueStream().map(JsonNode::asString).toList();
                problems.add("'%s' must be one of %s, not '%s'".formatted(property.getKey(), names, value.asString()));
            }
        }
        return problems;
    }
}
