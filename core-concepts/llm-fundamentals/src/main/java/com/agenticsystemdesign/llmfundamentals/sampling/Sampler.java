package com.agenticsystemdesign.llmfundamentals.sampling;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.random.RandomGenerator;

/**
 * The sampler: picks one token from the probabilities the model gives it. This is the part a server runs
 * after every forward pass, written out so each knob is visible.
 * <ul>
 *   <li><b>temperature</b> reshapes the distribution: p_i becomes p_i^(1/T), renormalised. T&lt;1 sharpens
 *       it (favourites win more often), T&gt;1 flattens it, T=0 means always the top token (greedy).</li>
 *   <li><b>top-k</b> keeps only the k most likely tokens.</li>
 *   <li><b>top-p</b> keeps the smallest set of top tokens whose probabilities add up to at least p.</li>
 * </ul>
 */
public final class Sampler {

    private Sampler() { }

    public record Candidate(String token, double probability) { }

    public static List<Candidate> applyTemperature(List<Candidate> dist, double temperature) {
        List<Candidate> sorted = sorted(dist);
        if (temperature <= 0) {
            List<Candidate> greedy = new ArrayList<>();
            for (int i = 0; i < sorted.size(); i++) {
                greedy.add(new Candidate(sorted.get(i).token(), i == 0 ? 1.0 : 0.0));
            }
            return greedy;
        }
        // In log space, minus the largest weight: p^(1/T) for a tiny T underflows to 0 for every token.
        double max = Math.log(sorted.getFirst().probability()) / temperature;
        List<Candidate> scaled = new ArrayList<>();
        for (Candidate c : sorted) {
            scaled.add(new Candidate(c.token(), Math.exp(Math.log(c.probability()) / temperature - max)));
        }
        return normalise(scaled);
    }

    public static List<Candidate> topK(List<Candidate> dist, int k) {
        return normalise(sorted(dist).subList(0, Math.min(k, dist.size())));
    }

    public static List<Candidate> topP(List<Candidate> dist, double p) {
        List<Candidate> kept = new ArrayList<>();
        double cumulative = 0;
        for (Candidate c : sorted(dist)) {
            kept.add(c);
            cumulative += c.probability();
            if (cumulative >= p) {
                break;
            }
        }
        return normalise(kept);
    }

    /** One draw: each token is picked with a chance equal to its probability. */
    public static String draw(List<Candidate> dist, RandomGenerator random) {
        double r = random.nextDouble();
        double cumulative = 0;
        for (Candidate c : dist) {
            cumulative += c.probability();
            if (r < cumulative) {
                return c.token();
            }
        }
        return dist.getLast().token();
    }

    /** How often each token comes out of {@code n} draws, most frequent first. */
    public static Map<String, Integer> tally(List<Candidate> dist, int n, RandomGenerator random) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (Candidate c : dist) {
            counts.put(c.token(), 0);
        }
        for (int i = 0; i < n; i++) {
            counts.merge(draw(dist, random), 1, Integer::sum);
        }
        Map<String, Integer> byCount = new LinkedHashMap<>();
        counts.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                .forEach(e -> byCount.put(e.getKey(), e.getValue()));
        return byCount;
    }

    static List<Candidate> normalise(List<Candidate> dist) {
        double total = dist.stream().mapToDouble(Candidate::probability).sum();
        return dist.stream().map(c -> new Candidate(c.token(), total == 0 ? 0 : c.probability() / total)).toList();
    }

    private static List<Candidate> sorted(List<Candidate> dist) {
        return dist.stream().sorted(Comparator.comparingDouble(Candidate::probability).reversed()).toList();
    }
}
