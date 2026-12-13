package com.agenticsystemdesign.rag.retrieve;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.rag.gateway.ModelGateway;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Components 9 and 10: the reranker decides what makes the cutoff; the budget decides what fits. */
class ChoosingTheContextTest extends IndexedCorpusTest {

    /**
     * The cross-encoder's best score per document for {@link #QUESTION}, measured on 2026-12-13
     * (ms-marco-MiniLM-L6-v2, ONNX in the JVM, the same 50 fused candidates; see CrossEncoderRerankerLiveTest).
     * The scripted reranker plays them back so the test needs no model file.
     */
    static final Map<String, Double> CROSS_ENCODER = Map.of(
            "pm-1876", 6.12, "ledger-rollback", 5.12, "schema-recovery", 4.10, "ledger-rollback-legacy", 3.30,
            "pm-2291", 3.03, "pm-1902", 2.24, "ledger-oncall-handbook", -0.41, "finding-a-healthy-release", -2.32);

    static final String QUESTION = "ledger rollback health checks still red, what now?";

    @Autowired
    ModelGateway gateway;

    @Test
    void theRerankerLiftsTheRunbookIntoTheCutoffAndThePromptStaysInsideItsBudget() {
        scriptedReranker.scoreWith((query, c) -> CROSS_ENCODER.getOrDefault(c.docId(), -10.0));

        // Fusion alone puts the outdated runbook (its "--force-drain is safe at any time") first, and the current
        // one misses a cutoff of 2. The cutoff comes after the rerank, so the reranker's reading decides.
        ContextSet fusedOnly = search("ana", QUESTION, defaults().withRerank(false).withTopK(2));
        ContextSet reranked = search("ana", QUESTION, defaults().withTopK(2));
        assertThat(promptDocs(fusedOnly)).containsExactly("ledger-rollback-legacy", "pm-1876");
        assertThat(promptDocs(reranked)).containsExactly("pm-1876", "ledger-rollback");
        assertThat(reranked.ranked().getFirst().rerankScore()).isEqualTo(6.12);

        // Room for the postmortem, the runbook and one small passage: the schema recovery guide (next in line)
        // doesn't fit and is cut; the smaller release guide further down still does.
        int smaller = tokens("finding-a-healthy-release");
        assertThat(tokens("schema-recovery")).isGreaterThan(smaller);
        int budget = tokens("pm-1876") + tokens("ledger-rollback") + smaller;
        ContextSet context = search("ana", QUESTION, defaults().withTopK(3).withPassageBudget(budget));

        assertThat(promptDocs(context)).containsExactly("pm-1876", "ledger-rollback", "finding-a-healthy-release");
        assertThat(context.passages()).extracting(Passage::label).containsExactly("S1", "S2", "S3");
        assertThat(context.tokens()).isLessThanOrEqualTo(budget);
        assertThat(context.cut()).extracting(Candidate::docId).contains("schema-recovery", "ledger-rollback-legacy");
        // The unit is the parent section: the runbook arrives whole, its rollback step with its warning, and the
        // postmortem's several matching chunks make one passage, not several copies of it.
        assertThat(context.passages().get(1).text()).contains("run it again with `--skip-drain`")
                .contains("Never pass `--skip-drain` while a schema migration is pending");
        assertThat(context.passages().getFirst().matchedChunkIds()).hasSizeGreaterThan(1);
    }

    private int tokens(String docId) {
        return gateway.estimateTokens(IndexFixture.read(docId).body());
    }
}
