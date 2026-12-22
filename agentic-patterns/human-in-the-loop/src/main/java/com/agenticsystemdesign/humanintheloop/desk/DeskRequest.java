package com.agenticsystemdesign.humanintheloop.desk;

import com.agenticsystemdesign.humanintheloop.action.Order;

/** One customer's message. The order is as it was when the message came in: the agent's prompt is made from it. */
public record DeskRequest(String runId, Order order, String message, long expirySeconds) { }
