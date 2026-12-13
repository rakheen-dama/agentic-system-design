package com.agenticsystemdesign.rag.retrieve;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reciprocal rank fusion (Cormack, Clarke and Büttcher, SIGIR 2009): each list votes {@code 1 / (k + rank)} for
 * every chunk it found, and the votes add up. It uses ranks only, never the raw scores, so BM25's unbounded scores
 * and cosine distances need no common scale. A chunk both searches found near the top beats one that only one of
 * them liked; {@code k} (60 by default) keeps the very first places from dominating.
 */
public final class Rrf {

    private final int k;

    public Rrf(int k) {
        if (k < 1) {
            throw new IllegalArgumentException("rrf k must be positive");
        }
        this.k = k;
    }

    /**
     * @param keyword the BM25 list, best first
     * @param vector  the nearest-neighbour list, best first
     * @param limit   how many fused candidates to keep
     * @return the union, best first (ties by chunk id, so a rerun gives the same order), each with both ranks
     */
    public List<Candidate> fuse(List<Candidate> keyword, List<Candidate> vector, int limit) {
        Map<Long, Integer> keywordRanks = ranks(keyword);
        Map<Long, Integer> vectorRanks = ranks(vector);
        Map<Long, Candidate> union = new LinkedHashMap<>();
        keyword.forEach(c -> union.putIfAbsent(c.chunkId(), c));
        vector.forEach(c -> union.putIfAbsent(c.chunkId(), c));

        List<Candidate> fused = new ArrayList<>();
        for (Candidate c : union.values()) {
            Integer kr = keywordRanks.get(c.chunkId());
            Integer vr = vectorRanks.get(c.chunkId());
            double score = vote(kr) + vote(vr);
            fused.add(new Candidate(c.chunkId(), c.docId(), c.revision(), c.buildId(), c.scheme(),
                    c.parentOrdinal(), c.title(), c.heading(), c.text(), kr, vr, score, null));
        }
        fused.sort(Comparator.comparingDouble(Candidate::fusedScore).reversed()
                .thenComparingLong(Candidate::chunkId));
        return List.copyOf(fused.subList(0, Math.min(limit, fused.size())));
    }

    private double vote(Integer rank) {
        return rank == null ? 0 : 1.0 / (k + rank);
    }

    private static Map<Long, Integer> ranks(List<Candidate> list) {
        Map<Long, Integer> ranks = new LinkedHashMap<>();
        for (int i = 0; i < list.size(); i++) {
            ranks.putIfAbsent(list.get(i).chunkId(), i + 1);
        }
        return ranks;
    }
}
