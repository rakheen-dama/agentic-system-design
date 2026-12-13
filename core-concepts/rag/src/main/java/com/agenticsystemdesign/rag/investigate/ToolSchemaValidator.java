package com.agenticsystemdesign.rag.investigate;

import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * Checks a tool call's arguments against the tool's schema before anything runs; each problem goes back to the
 * model in words it can act on. Only the subset the tools here use: an object of string properties,
 * {@code required}, and {@code additionalProperties: false}. That last one is a security rule as much as a format
 * rule: no tool takes a user, so an argument like {@code "user": "ana"} is refused, never ignored.
 * (context-engineering's validator covers more types.)
 */
final class ToolSchemaValidator {

    private ToolSchemaValidator() { }

    /** @return the problems found, empty when the arguments are valid */
    static List<String> validate(JsonNode schema, JsonNode args) {
        List<String> errors = new ArrayList<>();
        if (args == null || !args.isObject()) {
            return List.of("arguments must be a JSON object");
        }
        JsonNode properties = schema.path("properties");
        for (JsonNode required : schema.path("required")) {
            JsonNode value = args.get(required.asString());
            if (value == null || value.isNull() || (value.isString() && value.asString().isBlank())) {
                errors.add("missing required argument '" + required.asString() + "'");
            }
        }
        for (String name : args.propertyNames()) {
            if (!properties.has(name)) {
                errors.add("unknown argument '" + name + "'; allowed: "
                        + String.join(", ", properties.propertyNames()));
            } else if (!args.get(name).isString() && !args.get(name).isNull()) {
                errors.add("argument '" + name + "' must be a string");
            }
        }
        return errors;
    }
}
