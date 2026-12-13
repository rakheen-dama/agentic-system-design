package com.agenticsystemdesign.rag.retrieve;

import com.agenticsystemdesign.rag.trace.Stages;
import java.util.List;

/** Turns a question (and the conversation so far) into what search needs. */
public interface QueryPreparer {

    /**
     * @param runId   the run that pays for a rewrite call
     * @param history earlier turns, oldest first, read from the server's store
     */
    PreparedQuery prepare(String runId, String question, List<Turn> history, SearchOptions options, Stages stages);
}
