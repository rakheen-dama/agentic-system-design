package com.agenticsystemdesign.rag.retrieve;

import java.util.List;

/** A second, closer look at the candidates: reads each one next to the question and scores how well it answers. */
public interface Reranker {

    String id();

    /** @return the same candidates, each with its rerank score, best first */
    List<Candidate> rerank(String query, List<Candidate> candidates);
}
