package com.agenticsystemdesign.rag.retrieve;

import com.agenticsystemdesign.rag.ingest.Scheme;

/**
 * Names one parent section for good: a build's rows are written once and never changed, so the same key always
 * means the same text.
 */
public record ParentKey(long buildId, Scheme scheme, int ordinal) {

    public static ParentKey of(Candidate c) {
        return new ParentKey(c.buildId(), c.scheme(), c.parentOrdinal());
    }

    /** A parent's heading and text, as the {@code parents} table holds them. */
    public record Text(String heading, String text) { }
}
