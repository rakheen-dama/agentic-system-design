package com.agenticsystemdesign.rag.ingest;

import com.agenticsystemdesign.rag.source.SourceDocument;
import java.util.function.ToIntFunction;

/**
 * The exact text embedded for a chunk: where it sits (title and heading path), what it is about (the context
 * sentence, if the document has them), then the chunk itself. A chunk that says "re-run the last command" is
 * embedded together with "Ledger deploy rollback > Standard rollback", so its vector knows the subject.
 *
 * <p>It must fit the embedder whole. A longer input would be cut or averaged by the model, silently blurring its
 * vector, so it is refused instead: the chunker's limits are what keep it inside. Its hash is the embedding
 * cache's key: an unchanged input is never embedded again. Pure.
 */
public record EmbeddingInput(String text, int tokens) {

    public static EmbeddingInput of(String title, String heading, String context, String chunkText,
                                    ToIntFunction<String> counter, int maxTokens) {
        String where = heading.startsWith(title) ? heading : title + " > " + heading;
        String about = context == null || context.isBlank() ? "" : context.strip() + "\n";
        String text = where + "\n" + about + "\n" + chunkText;
        int tokens = counter.applyAsInt(text);
        if (tokens > maxTokens) {
            throw new IllegalStateException("embedding input for '%s' is %d tokens; the embedder reads at most %d"
                    .formatted(heading, tokens, maxTokens));
        }
        return new EmbeddingInput(text, tokens);
    }

    public String hash() {
        return SourceDocument.sha256(text);
    }
}
