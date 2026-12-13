package com.agenticsystemdesign.rag.ingest;

import com.agenticsystemdesign.rag.source.SourceDocument;
import java.util.List;

/**
 * Everything a new build needs, computed before any transaction opens: both schemes' plans, each chunk's context
 * sentence and vector. Publishing it is then only inserts and a compare-and-set.
 */
public record PreparedBuild(SourceDocument doc, List<ChunkPlan> plans, List<Row> rows, Work work) {

    public PreparedBuild {
        plans = List.copyOf(plans);
        rows = List.copyOf(rows);
    }

    /** One chunk as it will be stored: its scheme, its text, its context and what was embedded. */
    public record Row(Scheme scheme, ChildChunk chunk, String context, String inputHash, float[] embedding) { }

    /** What preparing cost: how much came from the caches and how much had to be computed. */
    public record Work(int embeddingsComputed, int embeddingsReused, int contextsComputed, int contextsReused,
                       int cachedPromptTokens) { }

    public int chunks(Scheme scheme) {
        return (int) rows.stream().filter(r -> r.scheme() == scheme).count();
    }
}
