package com.agenticsystemdesign.llmfundamentals.structured;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** JSON schemas live in {@code src/main/resources/schemas/}, where they can be read on their own. */
public final class Schemas {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    public static final JsonNode PLACE = load("place.schema.json");
    /** Evidence first: clause, quote, answer, then the decision. */
    public static final JsonNode REFUND_DECISION = load("refund-decision.schema.json");
    /** The same fields, decision first: the order that lets an early guess steer the rest. */
    public static final JsonNode REFUND_DECISION_FIRST = load("refund-decision-first.schema.json");

    private Schemas() { }

    private static JsonNode load(String name) {
        try (InputStream in = Schemas.class.getResourceAsStream("/schemas/" + name)) {
            if (in == null) {
                throw new IllegalStateException("missing schema " + name);
            }
            return JSON.readTree(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
