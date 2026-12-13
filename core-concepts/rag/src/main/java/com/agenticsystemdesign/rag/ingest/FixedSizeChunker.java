package com.agenticsystemdesign.rag.ingest;

import com.agenticsystemdesign.rag.source.SourceDocument;
import java.util.ArrayList;
import java.util.List;
import java.util.function.ToIntFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The contrast strategy: windows of {@code windowTokens} embedder tokens, each sharing {@code overlapTokens} with
 * the one before, blind to headings, paragraphs and code. It is what many pipelines start with, and it cuts
 * wherever the count runs out: a step and the warning in the next section can land in different windows. Each
 * window is its own parent, so the model reads only the window that was found.
 *
 * <p>Windows end between words (the tokenizer splits on whitespace first, so a word's tokens add up). Pure.
 */
public final class FixedSizeChunker implements Chunker {

    private static final Pattern WORD = Pattern.compile("\\S+");

    private final ToIntFunction<String> tokens;
    private final int windowTokens;
    private final int overlapTokens;

    public FixedSizeChunker(ToIntFunction<String> tokens, int windowTokens, int overlapTokens) {
        if (overlapTokens >= windowTokens) {
            throw new IllegalArgumentException("overlap must be smaller than the window");
        }
        this.tokens = tokens;
        this.windowTokens = windowTokens;
        this.overlapTokens = overlapTokens;
    }

    @Override
    public Scheme scheme() {
        return Scheme.FIXED;
    }

    @Override
    public ChunkPlan split(SourceDocument doc) {
        String text = withoutTitle(doc.body());
        List<int[]> words = new ArrayList<>(); // start, end, tokens
        Matcher m = WORD.matcher(text);
        while (m.find()) {
            int count = tokens.applyAsInt(m.group());
            if (count <= windowTokens) {
                words.add(new int[] {m.start(), m.end(), count});
                continue;
            }
            // One unbroken string longer than a window (a key, a hash, base64): cut it into slices that fit, or the
            // window would exceed the embedder and the document could never be indexed (found in review).
            int at = m.start();
            for (String slice : Markdown.slices(m.group(), windowTokens, tokens)) {
                words.add(new int[] {at, at + slice.length(), tokens.applyAsInt(slice)});
                at += slice.length();
            }
        }
        List<ParentSection> parents = new ArrayList<>();
        List<ChildChunk> chunks = new ArrayList<>();
        int start = 0;
        while (start < words.size()) {
            int end = start;
            int size = 0;
            while (end < words.size() && (end == start || size + words.get(end)[2] <= windowTokens)) {
                size += words.get(end++)[2];
            }
            String window = text.substring(words.get(start)[0], words.get(end - 1)[1]);
            int n = chunks.size();
            int count = tokens.applyAsInt(window);
            parents.add(new ParentSection(n, doc.title(), window, count));
            chunks.add(new ChildChunk(n, n, doc.title(), window, count));
            if (end == words.size()) {
                break;
            }
            int next = end; // step back until the next window repeats at least overlapTokens
            for (int shared = 0; next > start + 1 && shared < overlapTokens; ) {
                shared += words.get(--next)[2];
            }
            start = next;
        }
        return new ChunkPlan(Scheme.FIXED, parents, chunks);
    }

    private static String withoutTitle(String body) {
        String b = body.stripLeading();
        return b.startsWith("# ") ? b.substring(b.indexOf('\n') + 1) : b;
    }
}
