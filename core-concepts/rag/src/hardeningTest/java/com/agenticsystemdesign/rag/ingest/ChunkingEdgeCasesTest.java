package com.agenticsystemdesign.rag.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.rag.embed.BgeSmallEmbedder;
import com.agenticsystemdesign.rag.source.SourceDocument;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Review fixes in the chunkers: CommonMark fences, and nothing the embedder can't read whole. */
class ChunkingEdgeCasesTest {

    static final BgeSmallEmbedder EMBEDDER = new BgeSmallEmbedder();

    static SourceDocument doc(String body) {
        return new SourceDocument("d", 1, "Doc", "guide", Set.of("engineering"), false, body, false);
    }

    @Test
    void aShorterFenceInsideALongerOneIsCodeNotAHeadingOrABreak() {
        String body = """
                ## Example

                ````markdown
                ```
                inner
                ```

                ## not a heading
                ````

                ## Real heading

                Text.
                """;

        var sections = Markdown.sections(body, 2);

        assertThat(sections).extracting(Markdown.Section::heading).containsExactly("Example", "Real heading");
        assertThat(Markdown.blocks(sections.getFirst().text())).hasSize(1);
        assertThat(Markdown.isCode("Run this:\n\n```\nls\n```")).isTrue();
    }

    @Test
    void aCodeBlockOrAWordTooBigForTheEmbedderIsCutSoTheDocumentCanStillBeIndexed() {
        String bigCode = "```\n" + "echo one two three four five six seven eight nine ten\n".repeat(80) + "```";
        String longWord = "x9".repeat(1_500);
        SourceDocument d = doc("## Setup\n\n" + bigCode + "\n\n## Key\n\n" + longWord + "\n");

        for (Chunker chunker : java.util.List.of(new StructureAwareChunker(EMBEDDER::countTokens, 220, 900),
                new FixedSizeChunker(EMBEDDER::countTokens, 184, 24))) {
            for (ChildChunk c : chunker.split(d).chunks()) {
                // The embedding input (title, heading, the longest context sentence, the text) fits every time.
                EmbeddingInput.of(d.title(), c.heading(), "word ".repeat(80), c.text(), EMBEDDER::countTokens,
                        EMBEDDER.maxInputTokens());
            }
        }
    }
}
