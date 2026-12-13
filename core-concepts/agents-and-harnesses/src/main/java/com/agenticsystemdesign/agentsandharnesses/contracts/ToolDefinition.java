package com.agenticsystemdesign.agentsandharnesses.contracts;

/**
 * A tool as the model is shown it.
 *
 * @param name                 the wire name ({@link ToolName#wireName()})
 * @param parametersJsonSchema a JSON Schema object, as a string
 */
public record ToolDefinition(String name, String description, String parametersJsonSchema) {
}
