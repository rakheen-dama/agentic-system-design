package com.agenticsystemdesign.contextengineering.tools;

import com.agenticsystemdesign.contextengineering.agent.SessionOptions;

/**
 * Who a tool call is for. Tools take the customer from here, never from the model's arguments: a model can't look
 * up someone else's orders by writing a different customer id.
 */
public record ToolContext(String runId, String sessionId, String customerId, SessionOptions options) { }
