package com.agenticsystemdesign.promptchaining.check;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.MissingNode;

/** The two fields as the model filled them in. Nobody has checked them. A field that isn't there is null. */
public record FactSheet(String maker, Integer madeYear) {

    /** What the model writes when nobody from the makers file made the object. */
    public static final String NOT_LISTED = "NOT_LISTED";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    public static FactSheet read(String reply) {
        JsonNode json = json(reply);
        JsonNode maker = json.path("maker");
        JsonNode year = json.path("made_year");
        return new FactSheet(maker.isString() ? maker.stringValue() : null,
                year.isIntegralNumber() && year.canConvertToInt() ? year.intValue() : null);
    }

    /** The reply as JSON. A broken one reads as an empty one: a gate refuses it, and nothing throws. */
    public static JsonNode json(String reply) {
        try {
            return JSON.readTree(reply);
        } catch (JacksonException e) {
            return MissingNode.getInstance();
        }
    }
}
