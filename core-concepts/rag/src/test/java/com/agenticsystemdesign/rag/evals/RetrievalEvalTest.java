package com.agenticsystemdesign.rag.evals;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.rag.RagTest;
import com.agenticsystemdesign.rag.SeededWorld;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

/**
 * Component 14, the lesson's last step: decide which techniques to keep by running the same real questions through
 * each strategy and checking whether the evidence each answer needs reached the prompt. The whole corpus goes
 * through the real ingest; no model is called (follow-ups use the eval set's standalone rewrites, the reranker is
 * the scripted one).
 */
@RagTest
@Import(SeededWorld.class)
class RetrievalEvalTest {

    @Autowired
    SeededWorld world;

    @Autowired
    RetrievalEval eval;

    @Test
    void theRetrievalEvalTellsWhichStrategyPutTheEvidenceInThePrompt() throws Exception {
        world.seed();
        RetrievalEval.Report report = eval.run(Strategy.standard());
        Path file = eval.write(report);

        // Permissions hold for every strategy: nothing a user may not read ever reached their prompt.
        assertThat(report.rows()).allSatisfy(r -> assertThat(r.leaks()).isEmpty());

        // The production path puts every needed passage in the prompt.
        RetrievalEval.Row production = report.row("hybrid + rerank");
        assertThat(production.complete()).isEqualTo(production.questions());

        // Each search alone misses what the other finds: keywords miss the postmortem timeline (its words never
        // name the service), vectors miss a bare incident number.
        assertThat(report.row("keyword only").missed()).contains("q-skip-drain-incidents");
        assertThat(report.row("vector only").missed()).contains("q-incident-number");
        // Fusion keeps the timeline but ranks the incident just outside the cutoff; the rerank lifts it in.
        assertThat(report.row("hybrid (RRF)").missed()).containsExactly("q-incident-number");

        // Fixed windows lose the rollback warning; searching small chunks without their parents loses more.
        assertThat(report.row("  ...with fixed-size chunks").missed()).contains("q-rollback-keyword");
        assertThat(report.row("  ...without parent sections").complete()).isLessThan(production.complete());

        assertThat(Files.readString(file)).contains("| hybrid + rerank | 17/17 |");
    }
}
