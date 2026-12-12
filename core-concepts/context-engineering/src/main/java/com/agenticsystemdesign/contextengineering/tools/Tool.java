package com.agenticsystemdesign.contextengineering.tools;

import com.agenticsystemdesign.contextengineering.gateway.ToolDefinition;
import tools.jackson.databind.JsonNode;

/**
 * Something the model may ask our code to do. The model sees only the definition; the handler is ours. A tool that
 * changes something outside the conversation does its own system-side check before acting (see start_return).
 */
public record Tool(ToolDefinition definition, Handler handler) {

    public String name() {
        return definition.name();
    }

    @FunctionalInterface
    public interface Handler {

        /**
         * @param args arguments that already passed schema validation
         * @return the result as text; it becomes input tokens on the next call
         * @throws ToolException for a request our code refuses or can't serve; the message goes back to the model
         */
        String run(JsonNode args, ToolContext ctx);
    }

    /** A refusal or a failure the model should read and can react to (wrong id, not allowed, not eligible). */
    public static class ToolException extends RuntimeException {

        public ToolException(String message) {
            super(message);
        }
    }
}
