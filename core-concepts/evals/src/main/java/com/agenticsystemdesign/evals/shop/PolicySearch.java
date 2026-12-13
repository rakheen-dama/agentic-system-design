package com.agenticsystemdesign.evals.shop;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Keyword search (BM25) over the policy documents in force. Retrieval is not this module's lesson (rag builds it
 * in depth); it is here so a retrieval miss can happen and component evals can tell it from a generation failure.
 */
public final class PolicySearch {

    private static final double K1 = 1.2;
    private static final double B = 0.75;
    private static final Set<String> STOP = Set.of("a", "an", "the", "is", "are", "i", "my", "me", "to", "of",
            "for", "and", "or", "it", "can", "do", "does", "in", "on", "be", "what", "how", "if", "you", "your",
            "with", "this", "that", "was", "will", "not", "at", "by", "from", "get", "have", "has", "am");

    private PolicySearch() {
    }

    public static List<PolicyHit> search(List<PolicyDoc> docs, String query, int k) {
        List<String> q = tokens(query);
        if (docs.isEmpty() || q.isEmpty() || k <= 0) {
            return List.of();
        }
        List<List<String>> bodies = docs.stream().map(d -> tokens(d.title() + " " + d.body())).toList();
        double avg = bodies.stream().mapToInt(List::size).average().orElse(1);
        Map<String, Integer> df = new HashMap<>();
        for (List<String> body : bodies) {
            new HashSet<>(body).forEach(t -> df.merge(t, 1, Integer::sum));
        }
        List<PolicyHit> hits = new ArrayList<>();
        for (int i = 0; i < docs.size(); i++) {
            List<String> body = bodies.get(i);
            Map<String, Integer> tf = new HashMap<>();
            body.forEach(t -> tf.merge(t, 1, Integer::sum));
            double score = 0;
            for (String term : new HashSet<>(q)) {
                int f = tf.getOrDefault(term, 0);
                if (f == 0) {
                    continue;
                }
                double idf = Math.log(1 + (docs.size() - df.get(term) + 0.5) / (df.get(term) + 0.5));
                score += idf * f * (K1 + 1) / (f + K1 * (1 - B + B * body.size() / avg));
            }
            if (score > 0) {
                PolicyDoc d = docs.get(i);
                hits.add(new PolicyHit(d.docId(), d.version(), d.title(), d.body(), score));
            }
        }
        hits.sort(Comparator.comparingDouble(PolicyHit::score).reversed().thenComparing(PolicyHit::docId));
        return hits.subList(0, Math.min(k, hits.size()));
    }

    static List<String> tokens(String text) {
        List<String> out = new ArrayList<>();
        for (String t : text.toLowerCase(Locale.ROOT).split("[^a-z0-9]+")) {
            if (t.length() > 1 && !STOP.contains(t)) {
                out.add(stem(t));
            }
        }
        return out;
    }

    /** Crude plural/verb folding, enough for "refunds"/"refunded"/"refund". */
    private static String stem(String t) {
        if (t.length() > 5 && t.endsWith("ing")) {
            return t.substring(0, t.length() - 3);
        }
        if (t.length() > 4 && t.endsWith("ed")) {
            return t.substring(0, t.length() - 2);
        }
        if (t.length() > 3 && t.endsWith("s") && !t.endsWith("ss")) {
            return t.substring(0, t.length() - 1);
        }
        return t;
    }
}
