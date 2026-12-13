package com.agenticsystemdesign.rag.retrieve;

import com.agenticsystemdesign.rag.access.AccessScope;
import com.agenticsystemdesign.rag.trace.Stages;

/**
 * The online pipeline from a prepared query to the passages for the prompt: hybrid search, rerank, cutoff,
 * parents. Everything it reads comes from one snapshot of the index, filtered by the asker's scope.
 */
public interface Retrieval {

    ContextSet retrieve(AccessScope scope, PreparedQuery query, SearchOptions options, Stages stages);
}
