package com.agenticsystemdesign.memory.gateway;

import java.util.Collection;
import java.util.Optional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** The form of a JSON reply: every field is required, and the model writes them in this order. */
public final class Schema {

    /** Claude may answer "Same" where the schema says SAME (its docs say so). */
    private static final JsonMapper JSON =
            JsonMapper.builder().enable(MapperFeature.ACCEPT_CASE_INSENSITIVE_ENUMS).build();

    private final ObjectNode schema;

    public Schema() {
        this(JSON.createObjectNode().put("type", "object"));
    }

    private Schema(ObjectNode schema) {
        this.schema = schema;
    }

    public Schema text(String name) {
        field(name, "string");
        return this;
    }

    public Schema flag(String name) {
        field(name, "boolean");
        return this;
    }

    public Schema number(String name) {
        field(name, "integer");
        return this;
    }

    public Schema oneOf(String name, Collection<?> values) {
        var allowed = field(name, "string").putArray("enum");
        values.forEach(value -> allowed.add(value.toString()));
        return this;
    }

    /** @param type of the items, such as "integer"; most: null for no limit */
    public Schema list(String name, String type, Integer most) {
        return list(name, new Schema(JSON.createObjectNode().put("type", type)), most);
    }

    public Schema list(String name, Schema items, Integer most) {
        ObjectNode list = field(name, "array");
        if (most != null) {
            list.put("maxItems", most);
        }
        list.set("items", items.schema);
        return this;
    }

    public JsonNode json() {
        return schema;
    }

    private ObjectNode field(String name, String type) {
        schema.withArray("required").add(name);
        return schema.withObject("properties").putObject(name).put("type", type);
    }

    /** Empty if the reply was cut off or isn't what the schema asked for. */
    public static <T> Optional<T> read(ModelResponse reply, Class<T> type) {
        try {
            return reply.finishReason() == ModelResponse.FinishReason.LENGTH ? Optional.empty()
                    : Optional.ofNullable(JSON.readValue(reply.content(), type));
        } catch (JacksonException e) {
            return Optional.empty();
        }
    }
}
