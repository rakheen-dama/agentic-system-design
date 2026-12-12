package com.agenticsystemdesign.agentsandharnesses.tools;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/**
 * Checks a tool call's arguments against the tool's JSON schema before anything runs. A small model will sometimes
 * leave out a required field, invent one, or send a number as text; each error goes back to the model in words it
 * can act on.
 *
 * <p>Hand-written, and only the subset of JSON Schema the tools here use: an object with typed properties
 * (string, integer, number, boolean, array of strings), {@code required}, {@code enum} and
 * {@code additionalProperties: false}. Keeping it this small keeps it on one screen.
 */
public final class SchemaValidator {

    private SchemaValidator() { }

    /** @return the problems found, empty when the arguments are valid */
    public static List<String> validate(JsonNode schema, JsonNode args) {
        List<String> errors = new ArrayList<>();
        if (args == null || !args.isObject()) {
            errors.add("arguments must be a JSON object");
            return errors;
        }
        JsonNode properties = schema.path("properties");
        for (JsonNode required : schema.path("required")) {
            JsonNode value = args.get(required.asString());
            // A blank string counts as missing, unless the schema allows it with minLength 0 (edit_file's new_text:
            // replacing text with nothing is how a deletion is written).
            boolean blankAllowed = properties.path(required.asString()).path("minLength").asInt(1) == 0;
            if (value == null || value.isNull()
                    || (value.isString() && value.asString().isBlank() && !blankAllowed)) {
                errors.add("missing required argument '" + required.asString() + "'");
            }
        }
        boolean closed = !schema.path("additionalProperties").asBoolean(true);
        for (Iterator<Map.Entry<String, JsonNode>> it = args.properties().iterator(); it.hasNext(); ) {
            Map.Entry<String, JsonNode> field = it.next();
            JsonNode spec = properties.get(field.getKey());
            if (spec == null) {
                if (closed) {
                    errors.add("unknown argument '" + field.getKey() + "'; allowed: " + names(properties));
                }
                continue;
            }
            String problem = checkType(spec, field.getValue());
            if (problem != null) {
                errors.add("argument '" + field.getKey() + "' " + problem);
            }
        }
        return errors;
    }

    private static String checkType(JsonNode spec, JsonNode value) {
        if (value.isNull()) {
            return null; // a null optional argument is the same as leaving it out
        }
        String type = spec.path("type").asString("string");
        boolean ok = switch (type) {
            case "string" -> value.isString();
            case "integer" -> value.isIntegralNumber();
            case "number" -> value.isNumber();
            case "boolean" -> value.isBoolean();
            case "array" -> value.isArray() && allStrings(value);
            default -> true;
        };
        if (!ok) {
            return "must be " + (type.equals("array") ? "an array of strings" : "a " + type)
                    + ", got " + value.getNodeType().name().toLowerCase(java.util.Locale.ROOT);
        }
        JsonNode allowed = spec.has("enum") ? spec.get("enum") : spec.path("items").path("enum");
        if (allowed.isArray() && !allowed.isEmpty()) {
            for (JsonNode v : value.isArray() ? value : List.of(value)) {
                if (!contains(allowed, v.asString())) {
                    return "has '" + v.asString() + "', which is not one of " + allowed;
                }
            }
        }
        return null;
    }

    private static boolean allStrings(JsonNode array) {
        for (JsonNode v : array) {
            if (!v.isString()) {
                return false;
            }
        }
        return true;
    }

    private static boolean contains(JsonNode array, String value) {
        for (JsonNode v : array) {
            if (v.asString().equals(value)) {
                return true;
            }
        }
        return false;
    }

    private static String names(JsonNode properties) {
        List<String> names = new ArrayList<>();
        properties.propertyNames().forEach(names::add);
        return String.join(", ", names);
    }
}
