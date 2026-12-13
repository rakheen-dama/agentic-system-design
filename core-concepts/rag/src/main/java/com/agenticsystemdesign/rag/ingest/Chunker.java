package com.agenticsystemdesign.rag.ingest;

import com.agenticsystemdesign.rag.source.SourceDocument;

/** Cuts a document into parents and chunks. Pure: same document in, same plan out. */
public interface Chunker {

    Scheme scheme();

    ChunkPlan split(SourceDocument doc);
}
