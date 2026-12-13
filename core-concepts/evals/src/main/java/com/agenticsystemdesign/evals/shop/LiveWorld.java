package com.agenticsystemdesign.evals.shop;

import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionOperations;

/**
 * The live shop, for one real customer conversation: the shop's date, the database's orders and policies, and the
 * payment provider. Guarantee: this is the only place money moves. The provider is {@link LivePayments}, a private
 * class only this constructor builds, and only {@link DefaultWorlds#live} calls it, so a fixture or a shadow world
 * has no way to get one.
 */
public final class LiveWorld implements World {

    private final LocalDate today;
    private final ShopStore store;
    private final Policies policies;
    private final LivePayments payments;

    LiveWorld(LocalDate today, ShopStore store, JdbcClient jdbc, TransactionOperations tx, String conversationId) {
        this.today = today;
        this.store = store;
        this.policies = new LibraryPolicies(store);
        this.payments = new LivePayments(jdbc, tx, conversationId);
    }

    @Override
    public LocalDate today() {
        return today;
    }

    @Override
    public Orders orders() {
        return store;
    }

    @Override
    public Policies policies() {
        return policies;
    }

    @Override
    public Payments payments() {
        return payments;
    }

    /**
     * The payment provider (a stub: a closed card declines, anything else succeeds). Each refund is one
     * transaction that locks the order: the ledger row and the order's new status commit together, and an order is
     * refunded at most once even if two conversations race for it (the second is declined).
     */
    private static final class LivePayments implements Payments {

        private final JdbcClient jdbc;
        private final TransactionOperations tx;
        private final String conversationId;

        private LivePayments(JdbcClient jdbc, TransactionOperations tx, String conversationId) {
            this.jdbc = jdbc;
            this.tx = tx;
            this.conversationId = conversationId;
        }

        @Override
        public LedgerEntry refund(String orderId, long amountCents) {
            return tx.execute(status -> {
                record Row(String status, boolean cardClosed) { }
                Row row = jdbc.sql("select status, card_closed from orders where order_id = ? for update")
                        .param(orderId).query((rs, n) -> new Row(rs.getString(1), rs.getBoolean(2))).optional()
                        .orElseThrow(() -> new IllegalArgumentException("no order " + orderId));
                boolean succeeds = !row.cardClosed() && "DELIVERED".equals(row.status());
                if (succeeds) {
                    jdbc.sql("update orders set status = 'REFUNDED' where order_id = ?").param(orderId).update();
                }
                LedgerEntry.Status result = succeeds ? LedgerEntry.Status.SUCCEEDED : LedgerEntry.Status.DECLINED;
                jdbc.sql("insert into refunds (conversation_id, order_id, amount_cents, status) values (?, ?, ?, ?)")
                        .params(conversationId, orderId, amountCents, result.name()).update();
                return entry(orderId, amountCents, result);
            });
        }

        @Override
        public List<LedgerEntry> ledger() {
            return jdbc.sql("select order_id, amount_cents, status from refunds where conversation_id = ? order by id")
                    .param(conversationId)
                    .query((rs, n) -> entry(rs.getString(1), rs.getLong(2),
                            LedgerEntry.Status.valueOf(rs.getString(3))))
                    .list();
        }

        private static LedgerEntry entry(String orderId, long amountCents, LedgerEntry.Status status) {
            return new LedgerEntry(orderId, amountCents, status,
                    status == LedgerEntry.Status.SUCCEEDED ? PaymentNotes.SENT : PaymentNotes.DECLINED);
        }
    }
}
