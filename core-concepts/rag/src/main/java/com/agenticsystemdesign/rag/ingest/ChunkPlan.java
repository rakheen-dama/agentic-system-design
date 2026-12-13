package com.agenticsystemdesign.rag.ingest;

import java.util.List;

/** One document cut by one scheme: every chunk names a parent in {@code parents}. */
public record ChunkPlan(Scheme scheme, List<ParentSection> parents, List<ChildChunk> chunks) {

    public ChunkPlan {
        parents = List.copyOf(parents);
        chunks = List.copyOf(chunks);
    }
}
