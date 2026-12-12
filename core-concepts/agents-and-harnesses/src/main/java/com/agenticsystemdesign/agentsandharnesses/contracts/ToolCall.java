package com.agenticsystemdesign.agentsandharnesses.contracts;

/**
 * A tool call as the model sent it.
 *
 * @param id            links the result to the call (the provider's id, or one the harness assigned)
 * @param name          the wire name the model used; may name a tool that doesn't exist or isn't in scope
 * @param argumentsJson the arguments exactly as sent: a JSON string the tool parses, possibly malformed
 */
public record ToolCall(String id, String name, String argumentsJson) {
}
