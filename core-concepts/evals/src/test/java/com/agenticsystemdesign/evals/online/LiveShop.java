package com.agenticsystemdesign.evals.online;

import java.time.LocalDate;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * A test's own customers and live orders, with unique ids, so production tests sharing one database never refund
 * each other's orders. The shop's date is 2026-12-13 (30-day window).
 */
public record LiveShop(JdbcClient jdbc) {

    public String customer() {
        return customer("c-w6-" + UUID.randomUUID().toString().substring(0, 8));
    }

    public String customer(String customerId) {
        jdbc.sql("insert into customers (customer_id, name) values (?, ?) on conflict do nothing")
                .params(customerId, "Test " + customerId).update();
        return customerId;
    }

    /** Headphones delivered on {@code deliveredOn}, at {@code priceCents}; the provider declines if the card closed. */
    public String order(String customerId, long priceCents, String deliveredOn, boolean cardClosed) {
        String orderId = "W6-" + UUID.randomUUID().toString().substring(0, 8);
        jdbc.sql("""
                        insert into orders (order_id, customer_id, item, category, price_cents, shipping_cents,
                                            delivered_on, status, card_closed)
                        values (?, ?, 'Arc headphones', 'HEADPHONES', ?, 800, ?, 'DELIVERED', ?)""")
                .params(orderId, customerId, priceCents, LocalDate.parse(deliveredOn), cardClosed).update();
        return orderId;
    }

    public String status(String orderId) {
        return jdbc.sql("select status from orders where order_id = ?").param(orderId).query(String.class).single();
    }

    /** Rows in the real ledger for the order. */
    public int refunds(String orderId) {
        return jdbc.sql("select count(*) from refunds where order_id = ?").param(orderId).query(Integer.class)
                .single();
    }

    public int shadowRefunds(String orderId) {
        return jdbc.sql("select count(*) from shadow_refunds where order_id = ?").param(orderId)
                .query(Integer.class).single();
    }
}
