package com.agenticsystemdesign.agentsandharnesses.tools;

import com.agenticsystemdesign.agentsandharnesses.contracts.ToolName;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A tool call's arguments, checked against the schema the model was shown ({@link ToolCatalog}): a JSON object,
 * only the properties it names, each of its type (and from its enum), the required ones present. Every problem is a
 * {@link ToolError} saying what to change. A JSON {@code null} counts as absent, never as the string "null".
 */
final class Arguments {

    private static final JsonMapper JSON = JsonMapper.shared();

    private final JsonNode values;

    private Arguments(JsonNode values) {
        this.values = values;
    }

    static Arguments parse(ToolName tool, String argumentsJson) {
        JsonNode values = read(argumentsJson);
        JsonNode schema = JSON.readTree(ToolCatalog.definition(tool).parametersJsonSchema());
        JsonNode properties = schema.get("properties");
        List<String> problems = new ArrayList<>();
        for (String name : values.propertyNames()) {
            JsonNode property = properties.get(name);
            JsonNode value = values.get(name);
            if (property == null) {
                problems.add("unknown argument '" + name + "'");
            } else if (!value.isNull() && !hasType(value, property.get("type").stringValue())) {
                problems.add("'" + name + "' must be a " + property.get("type").stringValue());
            } else if (property.has("enum") && !value.isNull() && !property.get("enum").values().contains(value)) {
                problems.add("'" + name + "' must be one of " + join(property.get("enum")));
            }
        }
        for (JsonNode required : schema.path("required")) {
            JsonNode value = values.get(required.stringValue());
            if (value == null || value.isNull()) {
                problems.add("'" + required.stringValue() + "' is required");
            }
        }
        if (!problems.isEmpty()) {
            throw new ToolError("Invalid arguments for " + tool.wireName() + ": " + String.join("; ", problems)
                    + ". It takes: " + String.join(", ", properties.propertyNames()) + ".");
        }
        return new Arguments(values);
    }

    /** A string argument, or null when it is absent or JSON null. */
    String text(String name) {
        JsonNode value = values.get(name);
        return value == null || value.isNull() ? null : value.stringValue();
    }

    /** An integer argument, or {@code otherwise} when it is absent or JSON null. */
    int integer(String name, int otherwise) {
        JsonNode value = values.get(name);
        return value == null || value.isNull() ? otherwise : value.intValue();
    }

    /** Arguments in one spelling whatever the whitespace, for the repeat hash; as sent if they aren't JSON. */
    static String canonical(String argumentsJson) {
        try {
            return JSON.writeValueAsString(read(argumentsJson));
        } catch (ToolError e) {
            return String.valueOf(argumentsJson);
        }
    }

    private static JsonNode read(String argumentsJson) {
        if (argumentsJson == null || argumentsJson.isBlank() || argumentsJson.strip().equals("null")) {
            return JSON.createObjectNode(); // no arguments at all
        }
        JsonNode values;
        try {
            values = JSON.readTree(argumentsJson);
        } catch (JacksonException e) {
            throw new ToolError("The arguments are not valid JSON (" + e.getOriginalMessage()
                    + "). Send one JSON object, e.g. {\"path\": \"src/shop/Checkout.java\"}.");
        }
        if (!values.isObject()) {
            throw new ToolError("The arguments must be one JSON object, e.g. {\"path\": \"src/shop/Checkout.java\"}.");
        }
        return values;
    }

    private static boolean hasType(JsonNode value, String type) {
        return switch (type) {
            case "string" -> value.isString();
            case "integer" -> value.isIntegralNumber() && value.canConvertToInt();
            case "boolean" -> value.isBoolean();
            default -> false;
        };
    }

    private static String join(JsonNode array) {
        return String.join(", ", array.values().stream().map(JsonNode::stringValue).toList());
    }
}
