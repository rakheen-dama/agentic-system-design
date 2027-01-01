package com.agenticsystemdesign.deepresearchagent.gateway;

import java.util.List;
import java.util.Locale;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** A form that a model fills in: its JSON schema, with every field required and their order kept, and its reading. */
public final class Form {

    private static final JsonNodeFactory JSON = JsonNodeFactory.instance;
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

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

    public static ObjectNode list(ObjectNode entry, int most) {
        ObjectNode field = type("array");
        field.set("items", entry);
        return field.put("maxItems", most);
    }

    /** The same as {@link #list}, with its keys in another order: the frozen prompts have both. */
    public static ObjectNode atMost(int most, ObjectNode entry) {
        ObjectNode field = type("array").put("maxItems", most);
        field.set("items", entry);
        return field;
    }

    /** @throws UnreadableReplyException unless the reply is one JSON object. What is in it is for the caller to check */
    public static JsonNode filledIn(ModelResponse reply) {
        try {
            JsonNode form = MAPPER.readTree(reply.content());
            if (form.isObject()) return form;
        } catch (JacksonException e) {
            // no JSON: below
        }
        throw new UnreadableReplyException();
    }

    public static String text(JsonNode form, String field) {
        if (!form.path(field).isString()) throw new UnreadableReplyException();
        return form.path(field).asString();
    }

    public static int number(JsonNode form, String field) {
        if (!form.path(field).isInt()) throw new UnreadableReplyException();
        return form.path(field).asInt();
    }

    /** Claude Haiku 5.5 may change the capitals of a value, says its documentation. None of ours differ by them alone. */
    public static <E extends Enum<E>> E oneOf(Class<E> values, JsonNode form, String field) {
        try {
            return Enum.valueOf(values, text(form, field).toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new UnreadableReplyException();
        }
    }

    private static ObjectNode type(String name) {
        return JSON.objectNode().put("type", name);
    }
}
