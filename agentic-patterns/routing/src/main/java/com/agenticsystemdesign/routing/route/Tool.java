package com.agenticsystemdesign.routing.route;

import com.agenticsystemdesign.routing.gateway.ToolDefinition;
import tools.jackson.databind.JsonNode;

/** What the model is told about a tool, and the code that runs when it asks for it. */
public record Tool(ToolDefinition definition, boolean writes, Action action) {

    /** The member comes from the request, never from the model. */
    public interface Action {

        /** @throws IllegalArgumentException for an argument it can't read; the message goes back to the model */
        Result run(String member, JsonNode arguments);
    }

    /** @param change what is different now, in words for the member; null when nothing is */
    public record Result(String content, String change) { }

    public String name() {
        return definition.name();
    }
}
