package com.agenticsystemdesign.dataanalystagent.support;

/** SQL that qwen3.5:4b wrote for questions of the demo. It runs, and its sums are far too high. */
public final class WrittenByTheModel {

    /** For "What did we take last weekend, all cinemas together?": each ticket counts once per snack of its order. */
    public static final String TICKETS_TIMES_SNACKS = """
            SELECT COALESCE(SUM(t.price) + COALESCE(SUM(s.amount), 0) + COALESCE(SUM(o.booking_fee), 0) \
            - COALESCE(SUM(r.amount), 0), 0) AS takings
            FROM orders o JOIN tickets t ON o.id = t.order_id LEFT JOIN snacks s ON o.id = s.order_id
            LEFT JOIN refunds r ON o.id = r.order_id
            WHERE (o.paid_at - INTERVAL '6 hours')::date BETWEEN '2026-04-11' AND '2026-04-12'""";

    /** For "How much did Ferry Road take on Saturday?", over the clean tables: each order counts once per ticket. */
    public static final String ORDERS_TIMES_TICKETS = """
            SELECT COALESCE(SUM(af.takings), 0) AS total_takings
            FROM order_facts af
            JOIN ticket_facts tf ON af.order_id = tf.order_id
            WHERE af.cinema = 'Ferry Road'
              AND tf.business_day = '2026-04-11'""";

    private WrittenByTheModel() { }
}
