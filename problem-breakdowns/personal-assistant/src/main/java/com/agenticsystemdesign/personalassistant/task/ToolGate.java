package com.agenticsystemdesign.personalassistant.task;

import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Whether one tool call may run. Pure: the task workflow asks it before every call.
 *
 * <p>Guarantee: <b>deny by default</b>. A call runs only if its tool is in the catalog and its arguments are a JSON
 * object that matches the tool's schema exactly: every required field present and not blank, each field of its type,
 * no field the schema doesn't name. Anything else becomes an error result the model can read and fix, and counts
 * toward the repair limit. Writes aren't decided here: they only ever reach the broker as proposals.
 */
public final class ToolGate {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** @param reason for the model, so it can fix the call; {@code args} the parsed arguments when allowed */
    public record Verdict(boolean allowed, String reason, JsonNode args) { }

    private ToolGate() {
    }

    public static Verdict check(String name, String rawArguments) {
        var tool = Tools.find(name);
        if (tool.isEmpty()) {
            return refuse("There is no tool named '%s'.".formatted(name));
        }
        JsonNode args = parse(rawArguments);
        if (args == null) {
            return refuse("The arguments for '%s' are not a JSON object: %s".formatted(name, rawArguments));
        }
        JsonNode schema = tool.get().parameters();
        List<String> problems = new ArrayList<>();
        for (JsonNode required : schema.path("required")) {
            JsonNode value = args.get(required.asString());
            if (value == null || value.isNull() || value.asString("").isBlank()) {
                problems.add("'" + required.asString() + "' is required");
            }
        }
        for (var field : args.properties()) {
            JsonNode property = schema.path("properties").get(field.getKey());
            if (property == null) {
                problems.add("'" + field.getKey() + "' is not a parameter");
            } else if (!field.getValue().isNull() && !ofType(field.getValue(), property.path("type").asString())) {
                problems.add("'" + field.getKey() + "' must be a " + property.path("type").asString());
            }
        }
        if (!problems.isEmpty()) {
            return refuse("Fix the arguments for '%s': %s.".formatted(name, String.join("; ", problems)));
        }
        return new Verdict(true, "", args);
    }

    private static boolean ofType(JsonNode value, String type) {
        return switch (type) {
            case "integer" -> value.isIntegralNumber() || (value.isString() && value.asString().matches("\\d{1,9}"));
            case "string" -> value.isString();
            default -> false;
        };
    }

    private static JsonNode parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            JsonNode node = JSON.readTree(raw);
            return node != null && node.isObject() ? node : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static Verdict refuse(String reason) {
        return new Verdict(false, reason, null);
    }
}
