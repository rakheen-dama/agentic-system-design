package com.agenticsystemdesign.supportagent.commerce;

import java.math.BigDecimal;
import java.time.Instant;

/** A refund as commerce recorded it. */
public record RefundOperation(String operationId, String idempotencyKey, String orderId, String itemId,
                              BigDecimal amountUsd, Status status, Instant createdAt) {

    public enum Status { PENDING, SUCCEEDED, FAILED }
}
