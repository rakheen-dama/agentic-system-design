package com.agenticsystemdesign.rag.retrieve;

import com.agenticsystemdesign.rag.RagProperties;
import com.agenticsystemdesign.rag.ingest.Scheme;

/**
 * Which retrieval techniques a question uses. The defaults are the production path; the demo switches pieces off
 * to show what each one is for.
 *
 * @param scheme              which chunking to search
 * @param keyword             BM25 over the chunks
 * @param vector              nearest neighbours of the query's embedding
 * @param enrichment          which fields BM25 matches (the chunk alone, plus title and heading, plus context)
 * @param rewrite             rewrite a follow-up into a standalone question before searching
 * @param rerank              let the reranker reorder the fused candidates before the cutoff
 * @param candidates          how many fused candidates go on to the reranker
 * @param topK                the cutoff
 * @param passageBudgetTokens the most the passages may take in the prompt
 * @param expandParents       hand the model each chunk's parent section rather than the chunk
 */
public record SearchOptions(Scheme scheme, boolean keyword, boolean vector, Enrichment enrichment, boolean rewrite,
                            boolean rerank, int candidates, int topK, int passageBudgetTokens,
                            boolean expandParents) {

    public enum Enrichment {
        /** The chunk's own words only. */
        NONE,
        /** Plus its document title and heading path. */
        HEADINGS,
        /** Plus the model-written context sentence (contextual retrieval). */
        CONTEXT
    }

    public SearchOptions {
        if (!keyword && !vector) {
            throw new IllegalArgumentException("at least one of keyword and vector search must be on");
        }
        if (topK < 1 || candidates < topK || passageBudgetTokens < 1) {
            throw new IllegalArgumentException("need 1 <= topK <= candidates and a positive passage budget");
        }
    }

    public static SearchOptions defaults(RagProperties.Retrieval r) {
        return new SearchOptions(Scheme.STRUCTURED, true, true, Enrichment.CONTEXT, true, true, r.candidates(),
                r.topK(), r.passageBudgetTokens(), true);
    }

    public SearchOptions withScheme(Scheme s) {
        return new SearchOptions(s, keyword, vector, enrichment, rewrite, rerank, candidates, topK,
                passageBudgetTokens, expandParents);
    }

    public SearchOptions withSearches(boolean k, boolean v) {
        return new SearchOptions(scheme, k, v, enrichment, rewrite, rerank, candidates, topK, passageBudgetTokens,
                expandParents);
    }

    public SearchOptions withEnrichment(Enrichment e) {
        return new SearchOptions(scheme, keyword, vector, e, rewrite, rerank, candidates, topK, passageBudgetTokens,
                expandParents);
    }

    public SearchOptions withRewrite(boolean r) {
        return new SearchOptions(scheme, keyword, vector, enrichment, r, rerank, candidates, topK,
                passageBudgetTokens, expandParents);
    }

    public SearchOptions withRerank(boolean r) {
        return new SearchOptions(scheme, keyword, vector, enrichment, rewrite, r, candidates, topK,
                passageBudgetTokens, expandParents);
    }

    public SearchOptions withTopK(int k) {
        return new SearchOptions(scheme, keyword, vector, enrichment, rewrite, rerank, Math.max(candidates, k), k,
                passageBudgetTokens, expandParents);
    }

    public SearchOptions withPassageBudget(int tokens) {
        return new SearchOptions(scheme, keyword, vector, enrichment, rewrite, rerank, candidates, topK, tokens,
                expandParents);
    }

    public SearchOptions withExpandParents(boolean e) {
        return new SearchOptions(scheme, keyword, vector, enrichment, rewrite, rerank, candidates, topK,
                passageBudgetTokens, e);
    }
}
