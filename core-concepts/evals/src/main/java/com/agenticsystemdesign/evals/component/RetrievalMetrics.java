package com.agenticsystemdesign.evals.component;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Retrieval on its own, against the case's relevant policy documents: did the right documents come back, and how
 * much of what came back was right? Duplicate ids (two versions of one document) count once, at their first rank.
 */
public final class RetrievalMetrics {

    private RetrievalMetrics() {
    }

    /** Share of the top k that is relevant (the denominator is k, as in the usual definition). */
    public static double precisionAtK(List<String> retrieved, Collection<String> relevant, int k) {
        requireK(k);
        return (double) hits(retrieved, relevant, k) / k;
    }

    /** Share of the relevant documents found in the top k; 1.0 when nothing is relevant (nothing to miss). */
    public static double recallAtK(List<String> retrieved, Collection<String> relevant, int k) {
        requireK(k);
        Set<String> wanted = Set.copyOf(relevant);
        return wanted.isEmpty() ? 1.0 : (double) hits(retrieved, wanted, k) / wanted.size();
    }

    private static long hits(List<String> retrieved, Collection<String> relevant, int k) {
        return new LinkedHashSet<>(retrieved).stream().limit(k).filter(relevant::contains).count();
    }

    private static void requireK(int k) {
        if (k < 1) {
            throw new IllegalArgumentException("k must be at least 1, not " + k);
        }
    }
}
