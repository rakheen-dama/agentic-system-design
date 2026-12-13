package com.agenticsystemdesign.rag.source;

import java.util.List;
import java.util.Optional;

/** The source system as the ingest sees it: read-only, always the latest revision. */
public interface SourceWiki {

    /** The document as the wiki holds it now (a retired one comes back with {@code retired = true}). */
    Optional<SourceDocument> latest(String docId);

    /** Every document id the wiki has ever held, retired ones included. */
    List<String> docIds();
}
