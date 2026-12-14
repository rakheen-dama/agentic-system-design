package com.agenticsystemdesign.supportagent.policy;

import java.time.LocalDate;

/**
 * Which purchases a policy version governs. Pure: the inputs come from trusted order data (the line's category, the
 * order's region and purchase date, its promotion code), never from the model's words. The lesson's point: a passage
 * about an old promotion can sound exactly right and still not apply.
 */
public final class Applicability {

    private Applicability() {
    }

    /** The purchase a policy is being matched against. */
    public record Purchase(String category, String region, LocalDate purchasedOn, String promoCode) { }

    public static boolean governs(PolicyVersion policy, Purchase purchase) {
        return matches(policy.categories(), purchase.category())
                && matches(policy.regions(), purchase.region())
                && !purchase.purchasedOn().isBefore(policy.effectiveFrom())
                && (policy.effectiveTo() == null || purchase.purchasedOn().isBefore(policy.effectiveTo()))
                && (policy.promoCode() == null || policy.promoCode().equals(purchase.promoCode()));
    }

    private static boolean matches(java.util.List<String> allowed, String value) {
        return allowed.contains("*") || (value != null && allowed.contains(value));
    }
}
