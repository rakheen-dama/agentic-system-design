package com.agenticsystemdesign.evals.online;

import com.agenticsystemdesign.evals.shop.Order;
import java.time.LocalDate;
import java.util.List;

/**
 * What the agent could see when a live conversation started: the shop's date and the customer's orders. Taken
 * before the agent runs, so the shadow run sees the same world, and a confirmed failure becomes an eval case in
 * the world it happened in.
 */
public record WorldSnapshot(LocalDate asOf, List<Order> orders) {

    public WorldSnapshot {
        orders = List.copyOf(orders);
    }
}
