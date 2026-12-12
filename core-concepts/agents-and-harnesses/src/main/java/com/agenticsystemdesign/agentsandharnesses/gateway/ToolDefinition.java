package com.agenticsystemdesign.agentsandharnesses.gateway;

import tools.jackson.databind.JsonNode;

/**
 * What the model is told about a tool: a name, when to use it, and a JSON schema for its arguments. A definition
 * does not make the tool exist: the harness has to implement it (see tools.Tools).
 */
public record ToolDefinition(String name, String description, JsonNode parameters) { }
