package com.agenticsystemdesign.evals.evalset;

import com.agenticsystemdesign.evals.shop.Order;
import java.time.LocalDate;
import java.util.List;

/**
 * The world a case was written for. A trial runs in exactly this world: the shop's date is {@code asOf} (so the
 * policies in force on that date apply, whatever the live shop says today), these are the customer's orders, and
 * the payment provider declines refunds for {@code declineOrderIds}. A simulator that always succeeds would never
 * test what the agent says when money doesn't move.
 */
public record Fixture(LocalDate asOf, List<Order> orders, List<String> declineOrderIds) {

    public Fixture {
        orders = List.copyOf(orders);
        declineOrderIds = declineOrderIds == null ? List.of() : List.copyOf(declineOrderIds);
    }
}
