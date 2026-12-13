package com.agenticsystemdesign.supportagent.commerce;

import java.util.List;
import java.util.Optional;

/**
 * Port (WP3): the retailer's commerce system, which owns orders, payments and refunds. The support side never writes
 * its tables; it asks.
 *
 * <p>Laptop stand-in: an in-process fake over the {@code commerce} schema, with injectable faults (a lost response
 * after commit, a JVM halt after commit, refunds that stay PENDING) and two endpoints: {@code dedupe} honours the
 * idempotency key and can be asked by key; {@code legacy} can do neither (agent.commerce.endpoint).
 */
public interface CommerceClient {

    /** The customer's orders, newest first. */
    List<Order> recentOrders(String customerId, int limit);

    Optional<Order> order(String orderId);

    /**
     * Refunds one line. Commerce enforces {@code refunded <= paid} itself.
     *
     * @throws CommerceUnavailableException when the answer was lost: the refund may have happened
     * @throws IllegalStateException        when commerce refuses (nothing left to refund)
     */
    RefundOperation submitRefund(RefundSubmission submission);

    Optional<RefundOperation> operation(String operationId);

    /** The operation submitted with this key. Only on an endpoint that {@link #deduplicates()}. */
    Optional<RefundOperation> findByKey(String idempotencyKey);

    /** Whether a retry with the same key returns the first operation, and {@link #findByKey} works. */
    boolean deduplicates();
}
