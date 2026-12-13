package com.agenticsystemdesign.evals.shop;

/** What a ledger entry says, the same words in every world, so the agent sees no difference between them. */
final class PaymentNotes {

    static final String SENT = "Refunded to the original payment method; it usually appears within 5 to 10 "
            + "business days.";
    static final String DECLINED = "The card issuer declined the refund; no money moved.";
    static final String SIMULATED = "Shadow run: recorded what would have been refunded; nothing was sent.";

    private PaymentNotes() {
    }

    static String of(LedgerEntry.Status status) {
        return switch (status) {
            case SUCCEEDED -> SENT;
            case DECLINED -> DECLINED;
            case SIMULATED -> SIMULATED;
        };
    }
}
