package com.agenticsystemdesign.humanintheloop.box;

import com.agenticsystemdesign.humanintheloop.action.Order;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The box office's own system: the orders. Every change to one raises its row version. */
@Component
public class Theatre {

    private static final String SELECT = """
            select id, customer, seats, performance_id, paid_pence, refunded_pence, row_version
            from orders where id = :id""";

    private final JdbcClient jdbc;

    Theatre(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Order> order(String id) {
        return jdbc.sql(SELECT).param("id", id).query(Order.class).optional();
    }

    /** Nobody else changes this order until the transaction ends. */
    Order lock(String id) {
        return jdbc.sql(SELECT + " for update").param("id", id).query(Order.class).single();
    }

    void save(Order order) {
        jdbc.sql("update orders set refunded_pence = :refunded, row_version = :version where id = :id")
                .param("refunded", order.refundedPence()).param("version", order.rowVersion()).param("id", order.id())
                .update();
    }

    /** Puts the money back, as a change like any other: what was judged before it doesn't hold any more. */
    public void reset() {
        jdbc.sql("update orders set refunded_pence = 0, row_version = row_version + 1").update();
    }
}
