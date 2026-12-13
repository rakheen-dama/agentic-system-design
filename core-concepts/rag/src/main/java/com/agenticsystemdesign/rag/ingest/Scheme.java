package com.agenticsystemdesign.rag.ingest;

import java.util.Locale;

/** How a document was cut into chunks. Both are indexed, so the demo can compare them on the same question. */
public enum Scheme {
    /** Split on headings and paragraphs, small chunks inside larger parent sections. */
    STRUCTURED,
    /** Fixed windows of tokens with a small overlap, blind to the document's structure (the contrast). */
    FIXED;

    /** The value stored in the {@code scheme} columns. */
    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Scheme of(String key) {
        return valueOf(key.toUpperCase(Locale.ROOT));
    }
}
