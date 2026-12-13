package com.agenticsystemdesign.rag.ingest;

import com.agenticsystemdesign.rag.embed.Embedder;
import com.agenticsystemdesign.rag.gateway.ModelGateway;
import com.agenticsystemdesign.rag.gateway.ModelRequest;
import com.agenticsystemdesign.rag.gateway.ModelResponse;
import com.agenticsystemdesign.rag.source.SourceDocument;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Component 4: a chunk that never names its subject ("14:05 On-call re-runs the last command") gets one sentence
 * that does ("...the 4 November ledger service rollback"), written by a model that read the whole document. The
 * sentence is stored in {@code chunks.context}, searched by BM25 and embedded with the chunk.
 *
 * <p>One gateway call per structured chunk, in order, so each call after the first reuses the document prefix
 * from the provider's cache ({@link ContextPrompt}). Thinking off, temperature 0, a short reply, capped to
 * {@link #MAX_CONTEXT_TOKENS} embedder tokens. Fixed windows get no context: they are the contrast.
 *
 * <p>Sentences are cached by (model, document content hash, chunk hash). The document hash is in the key because
 * the sentence depends on the whole document: <b>any edit recontextualizes every chunk of that document</b>, and
 * a real model may word an unchanged chunk's sentence differently, which changes its embedding input too. A
 * repeated ingest of the same content (a sweep after a crash, a lost publish) costs no model call.
 *
 * <p>A failed call fails the build: it is not published, the old build stays live, and the next sweep retries.
 */
@Component
public class Contextualizer {

    /** The cap on a context sentence, in embedder tokens: it leaves room for the chunk in the embedder's window. */
    public static final int MAX_CONTEXT_TOKENS = 80;
    static final int MAX_OUTPUT_TOKENS = 120;

    private final ModelGateway gateway;
    private final Embedder embedder;
    private final JdbcClient jdbc;

    public Contextualizer(ModelGateway gateway, Embedder embedder, JdbcClient jdbc) {
        this.gateway = gateway;
        this.embedder = embedder;
        this.jdbc = jdbc;
    }

    /** @param computed model calls made; {@code cachedPromptTokens} what the provider served from its cache */
    public record Contexts(Map<Integer, String> byChunk, int computed, int reused, int cachedPromptTokens) { }

    /** @param runId the document ingest's budget run: every call is charged to it and stops at its caps */
    public Contexts contextualize(String runId, SourceDocument doc, List<ChildChunk> chunks) {
        Map<Integer, String> byChunk = new HashMap<>();
        int computed = 0;
        int cachedTokens = 0;
        for (ChildChunk chunk : chunks) {
            String chunkHash = SourceDocument.sha256(chunk.heading() + "\n" + chunk.text());
            String context = cached(doc.contentHash(), chunkHash);
            if (context == null) {
                ModelResponse r = gateway.complete(new ModelRequest(runId, "contextualize",
                        ContextPrompt.messages(doc, chunk), List.of(), MAX_OUTPUT_TOKENS, false, null, 0.0));
                context = ContextPrompt.sanitize(r.content(), embedder::countTokens, MAX_CONTEXT_TOKENS);
                store(doc.contentHash(), chunkHash, context);
                computed++;
                cachedTokens += r.usage().cachedInputTokens();
            }
            byChunk.put(chunk.ordinal(), context);
        }
        return new Contexts(byChunk, computed, chunks.size() - computed, cachedTokens);
    }

    private String cached(String docHash, String chunkHash) {
        return jdbc.sql("SELECT context FROM context_cache WHERE model = ? AND doc_hash = ? AND chunk_hash = ?")
                .params(gateway.model(), docHash, chunkHash).query(String.class).optional().orElse(null);
    }

    private void store(String docHash, String chunkHash, String context) {
        jdbc.sql("INSERT INTO context_cache VALUES (?, ?, ?, ?) ON CONFLICT DO NOTHING")
                .params(gateway.model(), docHash, chunkHash, context).update();
    }
}
