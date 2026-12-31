package com.agenticsystemdesign.approvals;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/** The orders. The agent's refunds happen here and nowhere else. */
public class BoxOffice {

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;

    public BoxOffice(JdbcClient jdbc, TransactionTemplate transaction) {
        this.jdbc = jdbc;
        this.transaction = transaction;
    }

    public Order order(String id) {
        return jdbc.sql("select * from orders where id = ?").param(id).query(Order.class).single();
    }

    static String no(Decision decision) {
        return "NOT DONE, nothing was refunded. Tell the customer why: " + decision.reason();
    }

    /** @param decision null if nobody was asked. A yes counts for the version that was read, so it pays once. */
    public String refund(String orderId, int pounds, Decision decision) {
        return transaction.execute(status -> {
            Order now = jdbc.sql("select * from orders where id = ? for update").param(orderId)
                    .query(Order.class).single();
            if (decision == null && now.needsAPerson(pounds)) {
                return "NOT DONE, nothing was refunded: somebody at the box office has to say yes first.";
            }
            if (decision != null && !decision.yes()) {
                return no(decision);
            }
            if (decision != null && decision.read() != now.version()) {
                return "NOT DONE, nothing was refunded: the order has changed in the meantime. " + now;
            }
            if (!now.has(pounds)) {
                return now.tooMuch();
            }
            jdbc.sql("update orders set refunded = refunded + ?, version = version + 1 where id = ?")
                    .params(pounds, orderId).update();
            return "DONE: refunded £" + pounds + " to " + now.customer() + ".";
        });
    }
}
