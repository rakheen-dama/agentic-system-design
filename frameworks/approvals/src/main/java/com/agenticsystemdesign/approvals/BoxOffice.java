package com.agenticsystemdesign.approvals;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** The orders, and the till. */
@Component
public class BoxOffice {

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final Cards cards;

    public BoxOffice(JdbcClient jdbc, TransactionTemplate transaction, Cards cards) {
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.cards = cards;
    }

    /** One row, one read: what a person sees of the order always belongs to the version beside it. */
    public Order order(String id) {
        return jdbc.sql("select * from orders where id = ?").param(id).query(Order.class).single();
    }

    /** Pays if the order is as it was read, and writes on the card what came of it: both or neither. */
    public String refund(String orderId, int pounds, String card, int read) {
        return transaction.execute(status -> {
            int rows = jdbc.sql("""
                    update orders set refunded = refunded + ?, version = version + 1
                    where id = ? and ? between 1 and paid - refunded and version = ?""")
                    .params(pounds, orderId, pounds, read).update();
            Order now = order(orderId);
            String result = "£" + pounds + " was refunded.";
            if (rows == 0) {
                String why = now.version() == read ? "£" + pounds + " can't be refunded on this order."
                        : "the order has changed since a colleague looked at it.";
                result = "Nothing was refunded now: " + why + " Refunded so far: £" + now.refunded() + ".";
            }
            cards.result(card, result);
            return result;
        });
    }

    /** A colleague at the counter. */
    public void counter(String orderId, int pounds) {
        int rows = jdbc.sql("""
                update orders set refunded = refunded + ?, version = version + 1
                where id = ? and ? between 1 and paid - refunded""")
                .params(pounds, orderId, pounds).update();
        if (rows == 0) {
            throw new Conflict("the counter can't refund £" + pounds + " on this order");
        }
    }

    /** For the demo: no letters, no cards, nothing refunded. The version goes on, so an old yes stays old. */
    public void reset() {
        transaction.executeWithoutResult(status -> {
            jdbc.sql("update orders set refunded = 0, version = version + 1").update();
            jdbc.sql("delete from cards").update();
            jdbc.sql("delete from letters").update();
        });
    }
}
