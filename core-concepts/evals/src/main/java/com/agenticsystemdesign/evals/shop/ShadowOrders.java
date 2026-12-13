package com.agenticsystemdesign.evals.shop;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A shadow world's orders: the customer's orders as the live conversation saw them when it started (by the time a
 * shadow runs, live may have refunded one, and a shadow that saw REFUNDED would differ for that reason alone), with
 * this shadow's own simulated refunds applied, in memory. After a SIMULATED refund the order reads REFUNDED here, as
 * it would live, and nowhere else.
 */
final class ShadowOrders implements World.Orders {

    private final List<Order> snapshot;
    private final Set<String> refunded = ConcurrentHashMap.newKeySet();

    ShadowOrders(List<Order> snapshot) {
        this.snapshot = List.copyOf(snapshot);
    }

    void markRefunded(String orderId) {
        refunded.add(orderId);
    }

    @Override
    public Optional<Order> find(String customerId, String orderId) {
        return list(customerId).stream().filter(o -> o.orderId().equals(orderId)).findFirst();
    }

    @Override
    public List<Order> list(String customerId) {
        return snapshot.stream().filter(o -> o.customerId().equals(customerId))
                .map(o -> refunded.contains(o.orderId()) ? o.refunded() : o).toList();
    }
}
