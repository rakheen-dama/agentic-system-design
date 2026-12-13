package com.agenticsystemdesign.rag.ingest;

import com.agenticsystemdesign.rag.gateway.Message;
import com.agenticsystemdesign.rag.source.SourceDocument;
import java.util.ArrayList;
import java.util.List;
import java.util.function.ToIntFunction;

/**
 * The contextualizing prompt and what is kept of its reply. Pure.
 *
 * <p>Order matters for cost: the instruction and the whole document come first and are the same for every chunk
 * of the document; the chunk comes last. A provider's prefix cache (Ollama's KV cache, Anthropic's prompt cache)
 * then serves the document from cache for every chunk after the first, and usage shows it as cached input. The
 * document is its own user message, ahead of the chunk's, so the shared prefix is a whole message (what the
 * scripted model's cache imitation compares, and a block boundary for Anthropic) while the document stays data in
 * the user's turn, not part of the instructions.
 */
final class ContextPrompt {

    static final String INSTRUCTION = """
            You help a search index. You are given an internal document and one chunk of it. Write one short \
            sentence that situates the chunk within the document, so the chunk can be found by searches about \
            the document's subject. Name the service, system or incident the document is about, even when the \
            chunk itself doesn't. Reply with the sentence only, no preamble.""";

    private ContextPrompt() { }

    static List<Message> messages(SourceDocument doc, ChildChunk chunk) {
        return List.of(
                Message.system(INSTRUCTION),
                Message.user("<document title=\"%s\">\n%s</document>".formatted(doc.title(), doc.body()))
                        .withSection("document"),
                Message.user("<chunk heading=\"%s\">\n%s\n</chunk>".formatted(chunk.heading(), chunk.text()))
                        .withSection("chunk"));
    }

    /**
     * One short paragraph of plain text: the first paragraph, whitespace collapsed, wrapping quotes and a "Context:"
     * label dropped, then whole sentences up to {@code maxTokens} (words, if one sentence alone is too long). The
     * cap keeps every embedding input inside the embedder's window, whatever the model writes.
     */
    static String sanitize(String reply, ToIntFunction<String> tokens, int maxTokens) {
        String text = reply.strip().split("\\n\\s*\\n", 2)[0].replaceAll("\\s+", " ")
                .replaceFirst("^(?i)context:\\s*", "").replaceAll("^[\"']|[\"']$", "").strip();
        if (tokens.applyAsInt(text) <= maxTokens) {
            return text;
        }
        StringBuilder kept = new StringBuilder();
        for (String sentence : text.split("(?<=[.!?])\\s+")) {
            String next = kept.isEmpty() ? sentence : kept + " " + sentence;
            if (tokens.applyAsInt(next) > maxTokens) {
                break;
            }
            kept.setLength(0);
            kept.append(next);
        }
        if (!kept.isEmpty()) {
            return kept.toString();
        }
        List<String> words = new ArrayList<>(List.of(text.split(" ")));
        while (!words.isEmpty() && tokens.applyAsInt(String.join(" ", words)) > maxTokens) {
            words.removeLast();
        }
        return String.join(" ", words);
    }
}
