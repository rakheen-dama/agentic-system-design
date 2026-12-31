package com.agenticsystemdesign.approvals;

import com.agenticsystemdesign.approvals.Cards.Card;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/** The orders. The agent's refunds happen here and nowhere else. */
public class BoxOffice {

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final Cards cards;

    public BoxOffice(JdbcClient jdbc, TransactionTemplate transaction, Cards cards) {
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.cards = cards;
    }

    public Order order(String id) {
        return jdbc.sql("select * from orders where id = ?").param(id).query(Order.class).single();
    }

    /** @param decision null if nobody was asked */
    public String refund(String orderId, int pounds, Decision decision) {
        return transaction.execute(status -> {
            Order now = jdbc.sql("select * from orders where id = ? for update").param(orderId)
                    .query(Order.class).single();
            if (decision == null ? now.needsAPerson(pounds) : !approved(now, pounds, decision)) {
                return "NOT DONE, nothing was refunded: the order has changed, or a colleague has to look at it first. " + now;
            }
            if (!now.has(pounds)) {
                return now.tooMuch();
            }
            jdbc.sql("update orders set refunded = refunded + ?, version = version + 1 where id = ?")
                    .params(pounds, orderId).update();
            return "DONE: refunded £" + pounds + " to " + now.customer() + ".";
        });
    }

    /** A yes is for one card: its order, its amount, the version that was read. Asking uses the card up. */
    private boolean approved(Order now, int pounds, Decision decision) {
        Card card = cards.useUp(decision.card());
        return card != null && decision.yes()
                && card.orderId().equals(now.id()) && card.pounds() == pounds && decision.read() == now.version();
    }
}
