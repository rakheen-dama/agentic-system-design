package com.agenticsystemdesign.rag.ingest;

/**
 * What search matches: one focused piece of a parent.
 *
 * @param heading the heading path it sits under, e.g. "Ledger deploy rollback > Exceptions"
 * @param tokens  size of {@code text} in the embedder's tokens
 */
public record ChildChunk(int ordinal, int parentOrdinal, String heading, String text, int tokens) { }
