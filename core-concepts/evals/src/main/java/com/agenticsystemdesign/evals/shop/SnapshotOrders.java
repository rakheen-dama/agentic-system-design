package com.agenticsystemdesign.evals.shop;

import java.util.List;
import java.util.Optional;

/**
 * The customer's orders as a live conversation saw them when it started, read-only. A shadow run reads these, not
 * the live table: by the time it runs, the live conversation may have refunded an order, and a shadow that saw
 * REFUNDED would differ from live for that reason alone. The shadow's own simulated refunds are applied on top, by
 * {@link ShadowOrders}.
 */
record SnapshotOrders(List<Order> orders) implements World.Orders {

    SnapshotOrders {
        orders = List.copyOf(orders);
    }

    @Override
    public Optional<Order> find(String customerId, String orderId) {
        return orders.stream().filter(o -> o.orderId().equals(orderId) && o.customerId().equals(customerId))
                .findFirst();
    }

    @Override
    public List<Order> list(String customerId) {
        return orders.stream().filter(o -> o.customerId().equals(customerId)).toList();
    }
}
