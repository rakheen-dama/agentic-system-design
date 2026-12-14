package com.agenticsystemdesign.personalassistant.memory;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reciprocal rank fusion (Cormack, Clarke and Büttcher, SIGIR 2009) of the full-text and the vector ranking of notes:
 * each list votes {@code 1 / (k + rank)} for every note it found, and the votes add up. Only ranks count, so
 * {@code ts_rank_cd} scores and cosine distances need no common scale, and a note both paths found beats one only one
 * path liked. Pure and deterministic: ties go to the older note (smaller id).
 */
public final class Rrf {

    /** The paper's constant: it keeps the first few places of one list from outvoting everything else. */
    public static final int K = 60;

    private Rrf() {
    }

    /** @return the union of both rankings (each best first, ids distinct), best first */
    public static List<Long> fuse(List<Long> textRanking, List<Long> vectorRanking) {
        Map<Long, Double> scores = new LinkedHashMap<>();
        vote(textRanking, scores);
        vote(vectorRanking, scores);
        List<Long> fused = new ArrayList<>(scores.keySet());
        fused.sort(Comparator.comparingDouble((Long id) -> scores.get(id)).reversed().thenComparing(id -> id));
        return List.copyOf(fused);
    }

    private static void vote(List<Long> ranking, Map<Long, Double> scores) {
        for (int rank = 1; rank <= ranking.size(); rank++) {
            scores.merge(ranking.get(rank - 1), 1.0 / (K + rank), Double::sum);
        }
    }
}
