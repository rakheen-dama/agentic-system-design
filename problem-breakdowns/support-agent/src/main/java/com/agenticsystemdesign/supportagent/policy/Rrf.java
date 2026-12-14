package com.agenticsystemdesign.supportagent.policy;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reciprocal rank fusion (Cormack, Clarke and Büttcher, SIGIR 2009) of the full-text and the vector ranking: each
 * list votes {@code 1 / (k + rank)} for every passage it found, and the votes add up. Only ranks count, so
 * {@code ts_rank_cd} scores and cosine distances need no common scale; a passage both paths found beats one only
 * one path liked. Pure, and deterministic: ties go to the smaller passage id.
 */
public final class Rrf {

    /** The paper's constant: it keeps the first few places of one list from outvoting everything else. */
    public static final int K = 60;

    private Rrf() {
    }

    /** @param matchedBy the paths that found it, {@code text} and/or {@code vector} */
    public record Fused(String id, double score, List<String> matchedBy) { }

    /** @return the union of both rankings (each best first, ids distinct), best first */
    public static List<Fused> fuse(List<String> textRanking, List<String> vectorRanking) {
        Map<String, Double> scores = new LinkedHashMap<>();
        Map<String, List<String>> paths = new LinkedHashMap<>();
        vote(textRanking, "text", scores, paths);
        vote(vectorRanking, "vector", scores, paths);
        List<Fused> fused = new ArrayList<>();
        scores.forEach((id, score) -> fused.add(new Fused(id, score, List.copyOf(paths.get(id)))));
        fused.sort(Comparator.comparingDouble(Fused::score).reversed().thenComparing(Fused::id));
        return List.copyOf(fused);
    }

    private static void vote(List<String> ranking, String path, Map<String, Double> scores,
                             Map<String, List<String>> paths) {
        for (int rank = 1; rank <= ranking.size(); rank++) {
            String id = ranking.get(rank - 1);
            scores.merge(id, 1.0 / (K + rank), Double::sum);
            paths.computeIfAbsent(id, k -> new ArrayList<>()).add(path);
        }
    }
}
