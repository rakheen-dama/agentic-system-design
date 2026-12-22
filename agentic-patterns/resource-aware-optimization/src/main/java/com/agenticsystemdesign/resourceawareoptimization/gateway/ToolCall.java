package com.agenticsystemdesign.resourceawareoptimization.gateway;

import tools.jackson.databind.JsonNode;

/**
 * A tool the model asked for: decoded output tokens, nothing more. The model doesn't run anything; our code reads
 * the name, checks the arguments and decides whether to run it.
 *
 * @param arguments    the parsed arguments, or null when the model didn't write a JSON object
 * @param rawArguments the arguments exactly as the model wrote them, for the error message when they didn't parse
 */
public record ToolCall(String id, String name, JsonNode arguments, String rawArguments) { }
