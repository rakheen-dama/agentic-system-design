package com.agenticsystemdesign.incidentinvestigationagent.gateway;

/**
 * A tool the model asked for: decoded output tokens, nothing more. The model doesn't run anything; the harness reads
 * the name, checks the arguments and decides whether to run it.
 *
 * <p>The arguments stay the JSON text the model wrote (possibly broken, on purpose or not): the tool layer parses and
 * validates them, and a string travels through Temporal payloads unchanged.
 */
public record ToolCall(String id, String name, String arguments) {

    public ToolCall {
        arguments = arguments == null ? "" : arguments;
    }
}
