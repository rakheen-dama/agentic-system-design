package com.agenticsystemdesign.agentsandharnesses.tools;

import com.agenticsystemdesign.agentsandharnesses.gateway.ToolDefinition;
import tools.jackson.databind.JsonNode;

/**
 * Something the model may ask the harness to do: the definition the model sees, and the code that does it.
 *
 * @param kind READ tools change nothing, so they may run in parallel and be retried; WRITE tools change the
 *             workspace or a store and run one at a time, in the order asked; CONTROL tools end or pause the run
 */
public record Tool(ToolDefinition definition, Kind kind, Handler handler) {

    public enum Kind { READ, WRITE, CONTROL }

    public String name() {
        return definition.name();
    }

    @FunctionalInterface
    public interface Handler {

        /**
         * @param args arguments that already passed schema validation
         * @throws ToolException          a request the tool refuses or can't serve; the message goes to the model
         * @throws TransientToolException a failure worth retrying (READ tools only)
         */
        ToolResult run(JsonNode args, ToolContext ctx);
    }
}
