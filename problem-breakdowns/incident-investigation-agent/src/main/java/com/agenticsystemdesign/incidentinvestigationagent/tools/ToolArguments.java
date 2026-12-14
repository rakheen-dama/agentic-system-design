package com.agenticsystemdesign.incidentinvestigationagent.tools;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.StreamSupport;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Checks a tool call's raw JSON against the tool's schema and normalises it. Pure: the schema the model was shown is
 * the only rule, so the two can't drift.
 *
 * <p>Every field must be a parameter; required fields must be present; integers may arrive as {@code "-30"};
 * enum values match case-insensitively and come out in their catalog spelling ({@code "Checkout-API"} becomes
 * {@code checkout-api}). Anything else is an {@link InvalidToolCall} naming every problem and the valid values, so
 * the model can repair the call (it counts toward the repair limit).
 */
public final class ToolArguments {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** Arguments after the check: strings and integers only, blank strings dropped. */
    public record Args(Map<String, Object> values) {

        public Args {
            values = Map.copyOf(values);
        }

        public static Args of(Map<String, Object> values) {
            return new Args(values);
        }

        public String text(String name) {
            return (String) values.get(name);
        }

        public Integer integer(String name) {
            return (Integer) values.get(name);
        }
    }

    private ToolArguments() { }

    public static Args check(String tool, JsonNode schema, String raw) {
        JsonNode args = parse(raw);
        if (args == null) {
            throw new InvalidToolCall("The arguments for %s are not a JSON object: %s".formatted(tool,
                    raw.length() > 200 ? raw.substring(0, 200) + "..." : raw));
        }
        JsonNode properties = schema.path("properties");
        Map<String, Object> values = new LinkedHashMap<>();
        List<String> problems = new ArrayList<>();
        for (var field : args.properties()) {
            JsonNode property = properties.get(field.getKey());
            if (property == null) {
                problems.add("'%s' is not a parameter (parameters: %s)".formatted(field.getKey(),
                        String.join(", ", properties.propertyNames())));
            } else if (!field.getValue().isNull()) {
                Object value = value(field.getKey(), field.getValue(), property, problems);
                if (value != null) {
                    values.put(field.getKey(), value);
                }
            }
        }
        for (JsonNode required : schema.path("required")) {
            if (!values.containsKey(required.asString()) && args.path(required.asString()).asString("").isBlank()) {
                problems.add("'" + required.asString() + "' is required");
            }
        }
        if (!problems.isEmpty()) {
            throw new InvalidToolCall("Fix the arguments for %s: %s.".formatted(tool, String.join("; ", problems)));
        }
        return new Args(values);
    }

    private static Object value(String name, JsonNode value, JsonNode property, List<String> problems) {
        if ("integer".equals(property.path("type").asString())) {
            Integer n = integer(value);
            if (n == null) {
                problems.add("'" + name + "' must be a whole number");
            } else if (property.has("minimum") && n < property.get("minimum").asInt()) {
                problems.add("'%s' must be at least %d".formatted(name, property.get("minimum").asInt()));
            }
            return n;
        }
        if (!value.isString() && !value.isNumber()) {
            problems.add("'" + name + "' must be a string");
            return null;
        }
        String text = value.asString().strip();
        if (text.isEmpty() || !property.has("enum")) {
            return text.isEmpty() ? null : text;
        }
        List<String> allowed = StreamSupport.stream(property.get("enum").spliterator(), false)
                .map(JsonNode::asString).toList();
        return allowed.stream().filter(a -> a.equalsIgnoreCase(text)).findFirst().orElseGet(() -> {
            problems.add("'%s' must be one of: %s (got '%s')".formatted(name, String.join(", ", allowed), text));
            return null;
        });
    }

    private static Integer integer(JsonNode value) {
        if (value.isNumber() && value.asDouble() == Math.rint(value.asDouble()) && Math.abs(value.asDouble()) < 1e6) {
            return value.asInt();
        }
        if (value.isString() && value.asString().strip().matches("[+-]?\\d{1,6}")) {
            return Integer.parseInt(value.asString().strip().replace("+", ""));
        }
        return null;
    }

    private static JsonNode parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return JSON.createObjectNode();
        }
        try {
            JsonNode node = JSON.readTree(raw);
            return node != null && node.isObject() ? node : null;
        } catch (RuntimeException e) {
            return null;
        }
    }
}
