package com.agenticsystemdesign.rag.ingest;

/**
 * What the model reads when one of its chunks is found: a group of neighbouring sections (structured) or the
 * window itself (fixed).
 *
 * @param tokens size in the embedder's tokens
 */
public record ParentSection(int ordinal, String heading, String text, int tokens) { }
