package com.agenticsystemdesign.evals.shop;

import java.util.List;

/**
 * The numbers the refund rules use, read from the policy documents in force on one date.
 *
 * @param returnWindowDays    days after delivery a delivered item can be returned
 * @param defectiveWindowDays days after delivery a confirmed defect is refunded in full, window or not
 * @param restockingPercent   kept from the price of opened earbuds (hygiene)
 */
public record PolicyTerms(int returnWindowDays, int defectiveWindowDays, int restockingPercent) {

    public static PolicyTerms from(List<PolicyDoc> inForce) {
        return new PolicyTerms(term(inForce, "returns-window", "window_days"),
                term(inForce, "defective-items", "window_days"),
                term(inForce, "opened-earbuds", "restocking_percent"));
    }

    private static int term(List<PolicyDoc> docs, String docId, String name) {
        return docs.stream().filter(d -> d.docId().equals(docId)).findFirst()
                .map(d -> d.terms().get(name))
                .orElseThrow(() -> new IllegalStateException("no " + docId + "." + name + " in force"));
    }
}
