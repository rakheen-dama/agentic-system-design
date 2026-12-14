package com.agenticsystemdesign.personalassistant.memory;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * What the user asked to forget stays forgotten. Guarantee: <b>the memory job can't learn a forgotten fact again</b>
 * from an old conversation (or a new one that repeats it). Every forget leaves tombstones; every write the job
 * proposes is checked against them first:
 * <ul>
 *   <li>a profile update whose key is tombstoned is refused (exact key);</li>
 *   <li>a note whose embedding is within the forget similarity (cosine) of a tombstone's is refused. A heuristic:
 *       a note that says the same thing in very different words can slip through, and one that is merely close in
 *       topic can be refused.</li>
 * </ul>
 * Pure; also decides which profile facts a forget request names.
 */
public final class ForgetFilter {

    /** @param profileKey the forgotten profile key, or null (a forgotten note or request) */
    public record Tombstone(String profileKey, float[] embedding) { }

    private final Set<String> keys;
    private final List<float[]> embeddings;
    private final double similarity;

    public ForgetFilter(List<Tombstone> tombstones, double similarity) {
        this.keys = tombstones.stream().map(Tombstone::profileKey).filter(Objects::nonNull)
                .collect(Collectors.toUnmodifiableSet());
        this.embeddings = tombstones.stream().map(Tombstone::embedding).filter(Objects::nonNull).toList();
        this.similarity = similarity;
    }

    public boolean refusesKey(String key) {
        return keys.contains(key);
    }

    public boolean refusesNote(float[] embedding) {
        return embeddings.stream().anyMatch(t -> cosine(t, embedding) >= similarity);
    }

    /**
     * Whether a forget request names a profile fact: every word of its key is in the request ("forget my home
     * address" names {@code home_address}), or the request and the value contain one another as whole words ("forget
     * 14 Pine Street").
     */
    public static boolean names(String what, String key, String value) {
        String request = words(what);
        if (request.isBlank()) {
            return false;
        }
        Set<String> said = new java.util.HashSet<>(Arrays.asList(request.split(" "))); // words may repeat
        boolean keyNamed = Arrays.stream(key.split("_")).filter(w -> !w.isEmpty()).allMatch(said::contains);
        String v = words(value);
        boolean valueNamed = !v.isBlank()
                && ((" " + request + " ").contains(" " + v + " ") || (" " + v + " ").contains(" " + request + " "));
        return keyNamed || valueNamed;
    }

    public static double cosine(float[] a, float[] b) {
        double dot = 0;
        double na = 0;
        double nb = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            na += a[i] * a[i];
            nb += b[i] * b[i];
        }
        return na == 0 || nb == 0 ? 0 : dot / Math.sqrt(na * nb);
    }

    private static String words(String text) {
        return text == null ? "" : text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").strip();
    }
}
