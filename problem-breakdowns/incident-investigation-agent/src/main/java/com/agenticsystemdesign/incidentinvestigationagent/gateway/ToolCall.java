package com.agenticsystemdesign.incidentinvestigationagent.gateway;

import java.util.Optional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A tool the model asked for: decoded output tokens, nothing more. The model doesn't run anything; the harness reads
 * the name, checks the arguments and decides whether to run it.
 *
 * <p>The arguments stay the JSON text the model wrote (possibly broken, on purpose or not): the tool layer parses and
 * validates them, and a string travels through Temporal payloads unchanged.
 */
public record ToolCall(String id, String name, String arguments) {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    public ToolCall {
        arguments = arguments == null ? "" : arguments;
    }

    /** The arguments as a JSON object (blank text: an empty one), or empty when the model's text isn't one. */
    public Optional<JsonNode> argumentsObject() {
        return parseObject(arguments);
    }

    public static Optional<JsonNode> parseObject(String json) {
        if (json == null || json.isBlank()) {
            return Optional.of(JSON.createObjectNode());
        }
        try {
            JsonNode node = JSON.readTree(json);
            return node != null && node.isObject() ? Optional.of(node) : Optional.empty();
        } catch (JacksonException e) {
            return Optional.empty();
        }
    }
}
