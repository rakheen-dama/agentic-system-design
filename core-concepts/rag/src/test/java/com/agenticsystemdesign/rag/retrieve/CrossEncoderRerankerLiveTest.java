package com.agenticsystemdesign.rag.retrieve;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The real cross-encoder on the corpus's fused candidates (needs {@code downloadReranker}; liveTest passes the
 * model directory). Its scores are what {@link ChoosingTheContextTest} plays back. Reported, not gated: the one
 * assertion is the lesson's claim for this question.
 *
 * <pre>./gradlew :core-concepts:rag:liveTest --tests '*CrossEncoderRerankerLiveTest'</pre>
 */
@Tag("live")
class CrossEncoderRerankerLiveTest extends IndexedCorpusTest {

    private static final Logger LOG = LoggerFactory.getLogger(CrossEncoderRerankerLiveTest.class);

    @Test
    void theCrossEncoderReadsEachCandidateNextToTheQuestion() {
        long load = System.nanoTime();
        try (CrossEncoderReranker crossEncoder =
                     new CrossEncoderReranker(Path.of(System.getProperty("rag.reranker.model-dir")))) {
            LOG.info("cross-encoder loaded in {} ms", (System.nanoTime() - load) / 1_000_000);
            for (String question : List.of(ChoosingTheContextTest.QUESTION, "How do I undo a bad ledger deploy?",
                    "Is it safe to skip the drain when rolling back the ledger?", "What does ERR_LEDGER_LOCK mean?")) {
                List<Candidate> fused = search("ana", question, defaults().withRerank(false)).ranked();
                long start = System.nanoTime();
                List<Candidate> reranked = crossEncoder.rerank(question, fused);
                LOG.info("{}\n  {} pairs in {} ms\n  fused:    {}\n  reranked: {}", question, fused.size(),
                        (System.nanoTime() - start) / 1_000_000, bestPerDoc(fused, false),
                        bestPerDoc(reranked, true));
                if (question.equals(ChoosingTheContextTest.QUESTION)) {
                    assertThat(bestPerDoc(reranked, true).keySet().stream().limit(2))
                            .contains("ledger-rollback");
                }
            }
        }
    }

    private static Map<String, String> bestPerDoc(List<Candidate> ranking, boolean withScore) {
        Map<String, String> best = new LinkedHashMap<>();
        for (Candidate c : ranking) {
            if (best.size() < 8) {
                best.putIfAbsent(c.docId(), withScore ? "%.2f".formatted(c.rerankScore()) : "");
            }
        }
        return best;
    }
}
