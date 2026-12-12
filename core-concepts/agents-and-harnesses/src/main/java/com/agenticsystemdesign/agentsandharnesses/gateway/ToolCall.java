package com.agenticsystemdesign.agentsandharnesses.gateway;

import tools.jackson.databind.JsonNode;

/**
 * A tool the model asked for: decoded output tokens, nothing more. The model doesn't run anything; the harness
 * reads the name, checks the arguments and decides whether to run it.
 *
 * @param arguments    the parsed arguments, or null when the model's JSON didn't parse
 * @param rawArguments the arguments exactly as the model wrote them, for the error message when they didn't parse
 */
public record ToolCall(String id, String name, JsonNode arguments, String rawArguments) {

    /**
     * Unparsed is always Java null. Read back from the run log, a JSON null becomes Jackson's NullNode, and every
     * "arguments == null" check downstream would quietly miss it (found by the compaction smoke test).
     */
    public ToolCall {
        if (arguments != null && (arguments.isNull() || arguments.isMissingNode())) {
            arguments = null;
        }
    }
}
