package com.agenticsystemdesign.supportagent.policy;

import java.util.List;

/**
 * Port (WP4): search_policy. Hybrid (Postgres full text + pgvector, fused by reciprocal rank), filtered by
 * applicability.
 *
 * <p>Guarantee: only passages of versions that govern the purchase come back. With an {@code orderId} (which must be
 * the customer's), the filter is built from the order's lines, region, purchase date and promotion; without one, from
 * the customer's region and today. The model's query only ranks.
 */
public interface PolicySearch {

    List<PolicyPassage> search(String customerId, String query, String orderId, int topK);
}
