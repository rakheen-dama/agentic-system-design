package com.agenticsystemdesign.evals.agent;

import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * Checks a tool call's arguments against the tool's schema before anything runs; each problem goes back to the
 * model in words it can act on. Only what these tools use: an object of string and number properties,
 * {@code required}, and no unknown arguments. That last one is a security rule as much as a format rule: no tool
 * takes a customer, so {@code "customer_id": "c-ben"} is refused, never ignored. (rag and context-engineering
 * build fuller validators.)
 */
final class ToolArguments {

    private ToolArguments() {
    }

    /** @return the problems found, empty when the arguments are valid */
    static List<String> problems(JsonNode schema, JsonNode args) {
        if (args == null || !args.isObject()) {
            return List.of("arguments must be a JSON object");
        }
        List<String> errors = new ArrayList<>();
        JsonNode properties = schema.path("properties");
        for (JsonNode required : schema.path("required")) {
            JsonNode value = args.get(required.asString());
            if (value == null || value.isNull() || (value.isString() && value.asString().isBlank())) {
                errors.add("missing required argument '" + required.asString() + "'");
            }
        }
        for (String name : args.propertyNames()) {
            JsonNode value = args.get(name);
            String type = properties.path(name).path("type").asString("");
            if (type.isEmpty()) {
                errors.add("unknown argument '" + name + "'"
                        + (properties.isEmpty() ? "; this tool takes no arguments"
                        : "; allowed: " + String.join(", ", properties.propertyNames())));
            } else if (value.isNull()) {
                // reported above if it was required
            } else if (type.equals("string") && !value.isString()) {
                errors.add("argument '" + name + "' must be a string");
            } else if (type.equals("number") && !value.isNumber()) {
                errors.add("argument '" + name + "' must be a number, e.g. 75.65");
            }
        }
        return errors;
    }
}
