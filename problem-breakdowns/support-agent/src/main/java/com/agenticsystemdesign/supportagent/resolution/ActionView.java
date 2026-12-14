package com.agenticsystemdesign.supportagent.resolution;

import java.math.BigDecimal;
import java.time.Instant;

/** An action as everyone reads it: the context assembler (live status), the customer's card, the rep console. */
public record ActionView(String actionId, String caseId, String customerId, String orderId, String itemId,
                         String itemName, Reason reason, Decision decision, String detail, BigDecimal amountUsd,
                         String policyId, Integer policyVersion, Risk risk, String riskReasons, ActionStatus status,
                         String bindingHash, String operationId, String judgeReviewId, Instant expiresAt,
                         Instant updatedAt) { }
