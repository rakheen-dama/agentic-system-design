package com.agenticsystemdesign.deepresearchagent.gateway;

import java.util.List;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** The JSON schema of a form that a model fills in. Every field is required, and their order is kept. */
public final class Form {

    private static final JsonNodeFactory JSON = JsonNodeFactory.instance;

    private Form() { }

    /** @param namesAndFields a name, its field, the next name, and so on */
    public static ObjectNode object(Object... namesAndFields) {
        ObjectNode fields = JSON.objectNode();
        ArrayNode required = JSON.arrayNode();
        for (int i = 0; i < namesAndFields.length; i += 2) {
            fields.set((String) namesAndFields[i], (ObjectNode) namesAndFields[i + 1]);
            required.add((String) namesAndFields[i]);
        }
        ObjectNode form = type("object");
        form.set("properties", fields);
        form.set("required", required);
        return form;
    }

    public static ObjectNode text() {
        return type("string");
    }

    public static ObjectNode number() {
        return type("integer");
    }

    public static ObjectNode number(int lowest, int highest) {
        return type("integer").put("minimum", lowest).put("maximum", highest);
    }

    public static ObjectNode oneOf(String... values) {
        return oneOf(List.of(values));
    }

    public static ObjectNode oneOf(List<String> values) {
        ArrayNode all = JSON.arrayNode();
        values.forEach(all::add);
        ObjectNode field = type("string");
        field.set("enum", all);
        return field;
    }

    public static ObjectNode list(int most, ObjectNode entry) {
        ObjectNode field = type("array").put("maxItems", most);
        field.set("items", entry);
        return field;
    }

    private static ObjectNode type(String name) {
        return JSON.objectNode().put("type", name);
    }
}
