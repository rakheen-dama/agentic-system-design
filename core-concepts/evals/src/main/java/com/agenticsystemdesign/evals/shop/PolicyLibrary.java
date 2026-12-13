package com.agenticsystemdesign.evals.shop;

import java.time.LocalDate;
import java.util.List;

/**
 * Every version of every policy document the shop has ever had (append-only). An eval trial's world reads the
 * versions in force on its case's date from here, so a case keeps the policy it was written for.
 */
public interface PolicyLibrary {

    List<PolicyDoc> all();

    default List<PolicyDoc> inForce(LocalDate date) {
        return all().stream().filter(d -> d.inForceOn(date)).toList();
    }

    default PolicyTerms terms(LocalDate date) {
        return PolicyTerms.from(inForce(date));
    }

    /** {@code docId@version} of every document in force on the date, sorted: part of a fixture's hash. */
    default List<String> refsInForce(LocalDate date) {
        return inForce(date).stream().map(PolicyDoc::ref).sorted().toList();
    }

    /** Keyword search over the versions in force on the date. */
    default List<PolicyHit> search(String query, int k, LocalDate date) {
        return PolicySearch.search(inForce(date), query, k);
    }
}
