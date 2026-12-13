package com.agenticsystemdesign.supportagent.commerce;

import java.math.BigDecimal;

/**
 * A request to refund one line. {@code idempotencyKey} is the action id: on the dedupe endpoint a second submission
 * with the same key returns the first operation. The legacy endpoint ignores it.
 */
public record RefundSubmission(String idempotencyKey, String orderId, String itemId, BigDecimal amountUsd) { }
