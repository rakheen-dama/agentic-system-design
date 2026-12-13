package com.agenticsystemdesign.rag.source;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Set;

/**
 * One document as the source system (the wiki) holds it now.
 *
 * @param revision      the wiki's own counter: every edit, share and retirement bumps it
 * @param groups        who may read it; not part of {@link #contentHash()}, so sharing needs no reindex
 * @param contextualize whether the ingest asks a model for a context sentence per chunk
 * @param retired       the document was removed from the wiki; the index must forget it
 */
public record SourceDocument(String docId, long revision, String title, String kind, Set<String> groups,
                             boolean contextualize, String body, boolean retired) {

    public SourceDocument {
        groups = Set.copyOf(groups);
    }

    /**
     * What decides whether the index needs a new build: everything that changes the chunks, their embeddings or
     * their context sentences. The groups are deliberately left out.
     */
    public String contentHash() {
        return sha256(title + "\u0000" + kind + "\u0000" + contextualize + "\u0000" + body);
    }

    public static String sha256(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
