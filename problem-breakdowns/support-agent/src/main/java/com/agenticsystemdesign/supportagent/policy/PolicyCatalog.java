package com.agenticsystemdesign.supportagent.policy;

import java.util.List;
import java.util.Optional;

/**
 * The policy store, the source of truth (human-authored, append-only versions). The search index is derived from it;
 * the Resolution Service decides from it directly.
 */
public interface PolicyCatalog {

    List<PolicyVersion> all();

    Optional<PolicyVersion> find(String policyId, int version);

    /** Publishes a new version (the next number for its id). Indexing follows from it (WP4's indexer). */
    PolicyVersion publish(PolicyVersion draft);

    /**
     * The general (non-promotion) version whose rule decides {@code reason} for this purchase: among the versions that
     * govern the purchase and have a rule for this reason, the one with the latest effective_from.
     */
    Optional<PolicyVersion> governing(String reason, Applicability.Purchase purchase);

    /**
     * Promotion versions that govern this purchase (its promo code, at its purchase date): they modify the general
     * rule (e.g. {@code cash_refund: false}), they don't replace it.
     */
    List<PolicyVersion> promotions(Applicability.Purchase purchase);
}
