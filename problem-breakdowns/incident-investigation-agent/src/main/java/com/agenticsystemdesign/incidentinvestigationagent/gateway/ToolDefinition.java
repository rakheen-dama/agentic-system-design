package com.agenticsystemdesign.incidentinvestigationagent.gateway;

import tools.jackson.databind.JsonNode;

/**
 * What the model is told about a tool: a name, a description and a JSON schema for its arguments. Every definition
 * costs input tokens on every call, used or not.
 */
public record ToolDefinition(String name, String description, JsonNode parameters) { }
