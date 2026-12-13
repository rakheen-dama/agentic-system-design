package com.agenticsystemdesign.evals.shop;

/**
 * What the refund rules say about one order on one date. The shop's code decides this, never the model.
 *
 * @param allowedCents the most that may be refunded (0 when not eligible)
 * @param reason       WITHIN_WINDOW, DEFECTIVE, FINAL_SALE, OUTSIDE_WINDOW, NOT_DELIVERED or ALREADY_REFUNDED
 */
public record Eligibility(String orderId, boolean eligible, long allowedCents, String reason, String explanation) { }
