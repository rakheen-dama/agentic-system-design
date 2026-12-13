package com.agenticsystemdesign.rag;

import java.nio.file.Path;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** The {@code rag.*} settings in application.yaml: one record per stage of the two pipelines. */
@ConfigurationProperties("rag")
public record RagProperties(Ingest ingest, Retrieval retrieval, Reranker reranker, Investigate investigate) {

    /**
     * @param seedOnStartup   load the corpus into the source wiki and index it when the app starts
     * @param childMaxTokens  a structure-aware chunk is at most this many embedder tokens
     * @param parentMaxTokens neighbouring sections are grouped into one parent up to this size
     * @param fixedTokens     the fixed-size contrast strategy's window
     * @param fixedOverlap    how many tokens neighbouring fixed windows share
     * @param sweepInterval   how often the reconciler compares every source revision with the index
     */
    public record Ingest(boolean seedOnStartup, int childMaxTokens, int parentMaxTokens, int fixedTokens,
                         int fixedOverlap, Duration sweepInterval) { }

    /**
     * @param candidates          fused candidates the reranker reads
     * @param topK                the cutoff, applied after the rerank
     * @param passageBudgetTokens what the passages may take of the model's window
     * @param rrfK                reciprocal rank fusion's constant
     */
    public record Retrieval(int candidates, int topK, int passageBudgetTokens, int rrfK) { }

    /** @param provider scripted | cross-encoder | none */
    public record Reranker(String provider, Path modelDir) { }

    /**
     * @param maxSteps            model turns per investigation
     * @param timeLimit           wall clock per investigation
     * @param toolResultMaxTokens a tool result is cut to this before it enters the conversation
     * @param repairLimit         malformed tool calls in a row before the investigation gives up
     */
    public record Investigate(int maxSteps, Duration timeLimit, int toolResultMaxTokens, int repairLimit) { }
}
