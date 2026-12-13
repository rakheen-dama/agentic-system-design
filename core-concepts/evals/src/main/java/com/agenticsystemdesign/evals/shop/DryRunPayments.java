package com.agenticsystemdesign.evals.shop;

import java.util.List;

/**
 * A shadow run's payments. Guarantee: they can't move money. A refund is written to {@code shadow_refunds} and
 * comes back SIMULATED; this class holds only the {@link ShopStore}, which never writes the live ledger, so there
 * is no path from here to the payment provider.
 */
public final class DryRunPayments implements World.Payments {

    private final ShopStore store;
    private final String conversationId;
    private final String versionId;

    DryRunPayments(ShopStore store, String conversationId, String versionId) {
        this.store = store;
        this.conversationId = conversationId;
        this.versionId = versionId;
    }

    @Override
    public LedgerEntry refund(String orderId, long amountCents) {
        store.recordShadowRefund(conversationId, versionId, orderId, amountCents);
        return new LedgerEntry(orderId, amountCents, LedgerEntry.Status.SIMULATED, PaymentNotes.SIMULATED);
    }

    @Override
    public List<LedgerEntry> ledger() {
        return store.shadowLedger(conversationId, versionId);
    }
}
