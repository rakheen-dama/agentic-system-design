package com.agenticsystemdesign.rag.ingest;

import com.agenticsystemdesign.rag.source.SourceDocument;

/**
 * What the index must do to catch up with the source, decided only from the latest source revision and the live
 * row, never from what a webhook said. That is why a late, repeated or out-of-order webhook is harmless: it only
 * makes the reconciler look again. Pure.
 */
public enum PublishDecision {

    /** The index already serves this revision or a newer one. */
    NOTHING,
    /** The document left the wiki: forget its build and its readers, leave a tombstone at this revision. */
    RETIRE,
    /** Only who may read it changed (same content hash): new readers, same build, no chunk touched. */
    ACL_ONLY,
    /** The content changed: chunk, contextualize, embed and publish a new build. */
    NEW_BUILD;

    /**
     * The {@code documents} row the index serves now.
     *
     * @param buildId     null for a tombstone (a retired document)
     * @param contentHash the content the live build was made from; null for a tombstone
     */
    public record Live(long indexedRevision, Long buildId, String contentHash) { }

    /** @param live null when the document was never indexed */
    public static PublishDecision decide(SourceDocument source, Live live) {
        if (live != null && live.indexedRevision() >= source.revision()) {
            return NOTHING;
        }
        if (source.retired()) {
            return RETIRE;
        }
        if (live != null && live.buildId() != null && source.contentHash().equals(live.contentHash())) {
            return ACL_ONLY;
        }
        return NEW_BUILD;
    }
}
