package com.agenticsystemdesign.evals.shop;

import java.time.LocalDate;
import java.util.List;

/**
 * A world's policies: the versions in force on a date, from the append-only library, and keyword search over
 * them. The same in every world; only the date differs (a case's pinned date, or the shop's).
 */
record LibraryPolicies(PolicyLibrary library) implements World.Policies {

    @Override
    public List<PolicyDoc> inForce(LocalDate date) {
        return library.inForce(date);
    }

    @Override
    public List<PolicyHit> search(String query, int k, LocalDate date) {
        return PolicySearch.search(library.inForce(date), query, k);
    }
}
