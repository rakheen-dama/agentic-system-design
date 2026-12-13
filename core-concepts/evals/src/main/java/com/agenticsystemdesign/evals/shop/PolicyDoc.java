package com.agenticsystemdesign.evals.shop;

import java.time.LocalDate;
import java.util.Map;

/**
 * One version of one policy document. Policies are append-only: a change is a new version with a new
 * {@code effectiveFrom}, so the policy in force on any date can always be found again (a case pins its date).
 *
 * @param effectiveTo null while in force
 * @param terms       the numbers the refund rules read, e.g. {@code window_days: 30}
 */
public record PolicyDoc(String docId, int version, LocalDate effectiveFrom, LocalDate effectiveTo, String title,
                        String body, Map<String, Integer> terms) {

    public PolicyDoc {
        terms = terms == null ? Map.of() : Map.copyOf(terms);
    }

    public boolean inForceOn(LocalDate date) {
        return !date.isBefore(effectiveFrom) && (effectiveTo == null || date.isBefore(effectiveTo));
    }

    public String ref() {
        return docId + "@" + version;
    }
}
