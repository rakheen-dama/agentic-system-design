package com.agenticsystemdesign.evals.shop;

import java.util.List;

/**
 * A shadow run's payments. Guarantee: they can't move money. A refund is written to {@code shadow_refunds} and never
 * sent; this class holds only the {@link ShopStore}, which never writes the live ledger, so there is no path from
 * here to the payment provider.
 *
 * <p>It answers as the live provider would, so the shadow version sees what it would see live: a refund to a closed
 * card (read from the live order, a read the shadow may make) comes back DECLINED; any other comes back SIMULATED and
 * the order reads REFUNDED in this shadow world from then on, so the guard refuses a second refund as it would live.
 */
public final class DryRunPayments implements World.Payments {

    private final ShopStore store;
    private final ShadowOrders orders;
    private final String conversationId;
    private final String versionId;

    DryRunPayments(ShopStore store, ShadowOrders orders, String conversationId, String versionId) {
        this.store = store;
        this.orders = orders;
        this.conversationId = conversationId;
        this.versionId = versionId;
    }

    @Override
    public LedgerEntry refund(String orderId, long amountCents) {
        LedgerEntry.Status status = store.cardClosed(orderId) ? LedgerEntry.Status.DECLINED
                : LedgerEntry.Status.SIMULATED;
        LedgerEntry entry = new LedgerEntry(orderId, amountCents, status, PaymentNotes.of(status));
        store.recordShadowRefund(conversationId, versionId, entry);
        if (status == LedgerEntry.Status.SIMULATED) {
            orders.markRefunded(orderId);
        }
        return entry;
    }

    @Override
    public List<LedgerEntry> ledger() {
        return store.shadowLedger(conversationId, versionId);
    }
}
