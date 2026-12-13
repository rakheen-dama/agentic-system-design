package com.agenticsystemdesign.rag.retrieve;

import java.util.List;

/**
 * One passage the model will read, under a label the server assigned.
 *
 * @param label           "S1", "S2"... in prompt order; the model cites these and nothing else
 * @param parentOrdinal   which parent section of the build this is
 * @param tokens          its size in the gateway's estimate (what the prompt budget counts)
 * @param matchedChunkIds the chunks inside it that search found
 */
public record Passage(String label, String docId, long revision, long buildId, int parentOrdinal, String title,
                      String heading, String text, int tokens, List<Long> matchedChunkIds) {

    public Passage {
        matchedChunkIds = List.copyOf(matchedChunkIds);
    }
}
