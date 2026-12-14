package com.agenticsystemdesign.supportagent.resolution;

/**
 * check_refund's arguments plus who is asking. {@code customerId} and {@code caseId} come from the case, never from
 * the model; {@code budgetKey} pays for a judge call, if one is needed.
 */
public record CheckRequest(String caseId, String customerId, String orderId, String itemId, Reason reason,
                           String budgetKey) { }
