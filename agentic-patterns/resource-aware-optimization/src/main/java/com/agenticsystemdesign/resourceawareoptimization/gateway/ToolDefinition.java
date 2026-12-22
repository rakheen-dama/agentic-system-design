package com.agenticsystemdesign.resourceawareoptimization.gateway;

import tools.jackson.databind.JsonNode;

/**
 * What the model is told about a tool: a name, a description and a JSON schema for the arguments it must write.
 * Every definition is input tokens on every call, used or not. No output schema: our code writes the result.
 */
public record ToolDefinition(String name, String description, JsonNode parameters) { }
