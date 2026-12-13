package com.agenticsystemdesign.evals.shop;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * Everything the support agent's tools can touch. Three worlds implement it:
 * <ul>
 *   <li>{@code FixtureWorld}: an eval trial's own throwaway world, built from its case's fixture (pinned date,
 *       orders, policies, payment behaviour, failures included);</li>
 *   <li>{@code LiveWorld}: the shop's database and payment provider, for real customers;</li>
 *   <li>a shadow world: live reads, with payments that only record what would have been refunded and answer as
 *       the live provider would (a closed card is declined), its own simulated refunds applied to its orders.</li>
 * </ul>
 * The agent can't tell them apart, which is the point: what it does in an eval is what it would do live.
 */
public interface World {

    /** The shop's date: a case's pinned date in an eval, the shop's clock live. */
    LocalDate today();

    Orders orders();

    Policies policies();

    Payments payments();

    interface Orders {

        /** Only the customer's own orders are visible: another customer's order is simply not found. */
        Optional<Order> find(String customerId, String orderId);

        List<Order> list(String customerId);
    }

    interface Policies {

        List<PolicyDoc> inForce(LocalDate date);

        default PolicyTerms terms(LocalDate date) {
            return PolicyTerms.from(inForce(date));
        }

        List<PolicyHit> search(String query, int k, LocalDate date);
    }

    interface Payments {

        /** Asks the provider to refund; the entry says what happened (a decline is an answer, not an exception). */
        LedgerEntry refund(String orderId, long amountCents);

        /** Every refund this world's payments were asked for, in order. */
        List<LedgerEntry> ledger();
    }
}
