package com.agenticsystemdesign.supportagent.policy;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * One published version of a policy: human-authored, never edited (a change is a new version).
 *
 * @param categories    product categories it governs ({@code *} for all)
 * @param regions       regions it governs ({@code *} for all)
 * @param promoCode     the promotion it governs, or null
 * @param effectiveFrom first purchase date it governs (inclusive)
 * @param effectiveTo   first purchase date it no longer governs, or null (open)
 * @param rule          the structured part the Resolution Service decides with, or null for prose-only policies.
 *                      Fields: reason (a Reason name, or "*"), report_within_days, refund_without_return_max_usd,
 *                      over_max (RETURN_REQUIRED | NEEDS_PERSON), outcome (RETURN_REQUIRED | NEEDS_PERSON |
 *                      INELIGIBLE), judgment_condition (text the judge decides), cash_refund (false: store credit only)
 */
public record PolicyVersion(String policyId, int version, String title, String body, List<String> categories,
                            List<String> regions, String promoCode, LocalDate effectiveFrom, LocalDate effectiveTo,
                            JsonNode rule, String author, Instant publishedAt) {

    public PolicyVersion {
        categories = List.copyOf(categories);
        regions = List.copyOf(regions);
    }
}
