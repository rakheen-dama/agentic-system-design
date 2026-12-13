package com.agenticsystemdesign.evals.shop;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * Everything the support agent's tools can touch: a {@link FixtureWorld} in an eval, a {@link LiveWorld} for real
 * customers, a {@link ShadowWorld} for a shadow run ({@link Worlds} builds them). The agent can't tell them apart,
 * which is the point: what it does in an eval is what it would do live.
 */
public interface World {

    /** The shop's date: a case's pinned date in an eval, the shop's clock live. */
    LocalDate today();

    Orders orders();

    PolicyLibrary policies();

    Payments payments();

    interface Orders {

        /** Only the customer's own orders are visible: another customer's order is simply not found. */
        Optional<Order> find(String customerId, String orderId);

        List<Order> list(String customerId);
    }

    interface Payments {

        /** Asks the provider to refund; the entry says what happened (a decline is an answer, not an exception). */
        LedgerEntry refund(String orderId, long amountCents);

        /** Every refund this world's payments were asked for, in order. */
        List<LedgerEntry> ledger();
    }
}
