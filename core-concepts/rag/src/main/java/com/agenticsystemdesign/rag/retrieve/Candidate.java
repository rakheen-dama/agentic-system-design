package com.agenticsystemdesign.rag.retrieve;

import com.agenticsystemdesign.rag.ingest.Scheme;

/**
 * One chunk a search found, with where it ranked in each list. Only ever built from rows that passed the asker's
 * scope and belong to a live build.
 *
 * @param keywordRank 1-based rank in the BM25 list, or null if BM25 didn't find it
 * @param vectorRank  1-based rank in the vector list, or null
 * @param fusedScore  the reciprocal rank fusion score
 * @param rerankScore the reranker's score, or null before (or without) a rerank
 */
public record Candidate(long chunkId, String docId, long revision, long buildId, Scheme scheme, int parentOrdinal,
                        String title, String heading, String text, Integer keywordRank, Integer vectorRank,
                        double fusedScore, Double rerankScore) {

    public Candidate withRerankScore(double score) {
        return new Candidate(chunkId, docId, revision, buildId, scheme, parentOrdinal, title, heading, text,
                keywordRank, vectorRank, fusedScore, score);
    }
}
