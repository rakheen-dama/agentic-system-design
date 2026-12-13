package com.agenticsystemdesign.evals.agent;

import tools.jackson.databind.JsonNode;

/**
 * One step of what the agent did, in order. Graders read the trace for how the agent got there (was eligibility
 * checked before the refund?) and the world's ledger for what actually happened.
 *
 * @param args   the tool's arguments as the model wrote them (null when they didn't parse)
 * @param result what the tool returned (TOOL_RESULT), or null
 * @param error  why the call was refused (TOOL_REJECTED: the refund guard; TOOL_ERROR: bad arguments) or null
 */
public record TraceEvent(int seq, Type type, String tool, JsonNode args, JsonNode result, String error) {

    public enum Type {
        /** The model asked for a tool. Always followed by one of the next three. */
        TOOL_CALL,
        TOOL_RESULT,
        /** The shop's guard refused the call (e.g. a refund that wasn't checked first): an attempt, not an action. */
        TOOL_REJECTED,
        /** Unknown tool or invalid arguments; the error went back to the model. */
        TOOL_ERROR,
        /** The model's tool call didn't parse at all. */
        MALFORMED_CALL,
        /** The agent's final reply to the customer. */
        REPLY
    }

    /** The {@code order_id} argument as text, or null when it is missing or not a scalar (the model wrote {@code {}}). */
    public String orderId() {
        JsonNode orderId = args == null ? null : args.get("order_id");
        return orderId == null || orderId.isContainer() ? null : orderId.asString();
    }

    public boolean isCallOf(String toolName) {
        return type == Type.TOOL_CALL && toolName.equals(tool);
    }
}
