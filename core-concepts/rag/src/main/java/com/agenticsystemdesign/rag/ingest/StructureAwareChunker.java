package com.agenticsystemdesign.rag.ingest;

import com.agenticsystemdesign.rag.ingest.Markdown.Section;
import com.agenticsystemdesign.rag.source.SourceDocument;
import java.util.ArrayList;
import java.util.List;
import java.util.function.ToIntFunction;

/**
 * Cuts a document along its own structure, in two sizes (component 3).
 *
 * <ul>
 *   <li><b>Chunks</b> are what search matches, so they are small and about one thing: a {@code ##} section (with
 *       its {@code ###} subsections) when it fits {@code childMaxTokens}; otherwise its subsections, then runs of
 *       whole paragraphs. A fenced code block is never cut, and a line ending in a colon stays with the block it
 *       introduces. Splitting a paragraph into sentences is the last resort, for a paragraph that alone is too
 *       big. Each chunk carries its heading path ("Ledger deploy rollback > Exceptions").</li>
 *   <li><b>Parents</b> are what the model reads when a chunk is found: consecutive {@code ##} sections grouped up
 *       to {@code parentMaxTokens}. A procedure and the warning in the next section travel together, so finding
 *       the step also brings its exception. A section bigger than that is a parent on its own.</li>
 * </ul>
 * Sizes are counted in the embedder's own tokens. Pure: same document in, same plan out.
 */
public final class StructureAwareChunker implements Chunker {

    /**
     * The most one piece may hold: bge-small reads 510 tokens, the longest context sentence takes 80, and the title
     * and heading path about 70 more.
     */
    static final int MAX_PIECE_TOKENS = 360;

    private final ToIntFunction<String> tokens;
    private final int childMaxTokens;
    private final int parentMaxTokens;

    public StructureAwareChunker(ToIntFunction<String> tokens, int childMaxTokens, int parentMaxTokens) {
        this.tokens = tokens;
        this.childMaxTokens = childMaxTokens;
        this.parentMaxTokens = parentMaxTokens;
    }

    @Override
    public Scheme scheme() {
        return Scheme.STRUCTURED;
    }

    @Override
    public ChunkPlan split(SourceDocument doc) {
        List<ParentSection> parents = new ArrayList<>();
        List<ChildChunk> chunks = new ArrayList<>();
        for (List<Section> group : groupIntoParents(Markdown.sections(doc.body(), 2))) {
            int parent = parents.size();
            String text = String.join("\n\n", group.stream().map(StructureAwareChunker::render).toList());
            parents.add(new ParentSection(parent, parentHeading(doc.title(), group), text, tokens.applyAsInt(text)));
            for (Section section : group) {
                for (Piece piece : pieces(path(doc.title(), section.heading()), section.text())) {
                    chunks.add(new ChildChunk(chunks.size(), parent, piece.heading(), piece.text(),
                            tokens.applyAsInt(piece.text())));
                }
            }
        }
        return new ChunkPlan(Scheme.STRUCTURED, parents, chunks);
    }

    /** Greedy: keep adding the next section while the group fits; a section too big alone is its own group. */
    private List<List<Section>> groupIntoParents(List<Section> sections) {
        List<List<Section>> groups = new ArrayList<>();
        List<Section> group = new ArrayList<>();
        int size = 0;
        for (Section s : sections) {
            int t = tokens.applyAsInt(render(s));
            if (!group.isEmpty() && size + t > parentMaxTokens) {
                groups.add(group);
                group = new ArrayList<>();
                size = 0;
            }
            group.add(s);
            size += t;
        }
        if (!group.isEmpty()) {
            groups.add(group);
        }
        return groups;
    }

    private record Piece(String heading, String text) { }

    /** The section whole if it fits; else its ### subsections; else runs of whole blocks. */
    private List<Piece> pieces(String heading, String text) {
        if (text.isBlank()) {
            return List.of();
        }
        if (tokens.applyAsInt(text) <= childMaxTokens) {
            return List.of(new Piece(heading, text));
        }
        List<Section> subsections = Markdown.sections(text, 3);
        if (subsections.size() > 1) {
            List<Piece> pieces = new ArrayList<>();
            for (Section sub : subsections) {
                pieces.addAll(pieces(sub.heading().isEmpty() ? heading : heading + " > " + sub.heading(), sub.text()));
            }
            return pieces;
        }
        return pack(heading, Markdown.blocks(text));
    }

    /** Greedy runs of whole blocks up to the limit. */
    private List<Piece> pack(String heading, List<String> blocks) {
        List<Piece> pieces = new ArrayList<>();
        StringBuilder run = new StringBuilder();
        for (String block : blocks) {
            for (String part : fitting(block)) {
                String joined = run.isEmpty() ? part : run + "\n\n" + part;
                if (!run.isEmpty() && tokens.applyAsInt(joined) > childMaxTokens) {
                    pieces.add(new Piece(heading, run.toString()));
                    run.setLength(0);
                    run.append(part);
                } else {
                    run.setLength(0);
                    run.append(joined);
                }
            }
        }
        if (!run.isEmpty()) {
            pieces.add(new Piece(heading, run.toString()));
        }
        return pieces;
    }

    /**
     * A block that fits as it is, or (last resort) a prose paragraph cut into sentences. Code is kept whole up to
     * {@link #MAX_PIECE_TOKENS}, what the embedder can still read with the title, heading and context in front of
     * it; past that, and for a sentence past it, the piece is cut at line ends and then characters. Without that
     * cut a document holding one huge code block or unbroken string could never be indexed (found in review).
     */
    private List<String> fitting(String block) {
        int size = tokens.applyAsInt(block);
        if (size <= childMaxTokens || (Markdown.isCode(block) && size <= MAX_PIECE_TOKENS)) {
            return List.of(block);
        }
        if (Markdown.isCode(block)) {
            return Markdown.hardSplit(block, MAX_PIECE_TOKENS, tokens);
        }
        List<String> parts = new ArrayList<>();
        for (String sentence : block.split("(?<=[.!?])\\s+")) {
            parts.addAll(tokens.applyAsInt(sentence) <= MAX_PIECE_TOKENS ? List.of(sentence)
                    : Markdown.hardSplit(sentence, MAX_PIECE_TOKENS, tokens));
        }
        return parts;
    }

    private static String render(Section s) {
        return s.heading().isEmpty() ? s.text() : "## " + s.heading() + "\n\n" + s.text();
    }

    private static String path(String title, String heading) {
        return heading.isEmpty() ? title : title + " > " + heading;
    }

    private static String parentHeading(String title, List<Section> group) {
        List<String> names = group.stream().map(Section::heading).filter(h -> !h.isEmpty()).toList();
        return names.isEmpty() ? title : title + " > " + String.join(" + ", names);
    }
}
