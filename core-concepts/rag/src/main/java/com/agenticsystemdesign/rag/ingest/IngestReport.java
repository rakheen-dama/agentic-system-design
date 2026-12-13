package com.agenticsystemdesign.rag.ingest;

/**
 * What one reconcile did, logged as one line and kept per document for {@code GET /ingest/status}.
 *
 * @param buildId             the build live after this reconcile (null for a retired document)
 * @param structuredChunks    chunks built by this reconcile (zero unless it made a new build)
 * @param embeddingsComputed  distinct embedding inputs the embedder had to compute
 * @param embeddingsReused    distinct embedding inputs served from the embedding cache
 * @param contextsComputed    context sentences a model wrote (one gateway call each)
 * @param contextsReused      context sentences served from the context cache
 * @param cachedPromptTokens  prompt tokens the provider served from its prefix cache across those calls
 * @param lostRaces           compare-and-sets that found the index moved by someone else (it then looked again)
 */
public record IngestReport(String docId, PublishDecision decision, long sourceRevision, Long buildId,
                           int structuredChunks, int fixedChunks, int embeddingsComputed, int embeddingsReused,
                           int contextsComputed, int contextsReused, int cachedPromptTokens, int lostRaces,
                           long millis) { }
