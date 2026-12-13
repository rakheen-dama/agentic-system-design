package com.agenticsystemdesign.rag.live;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.rag.RagProperties;
import com.agenticsystemdesign.rag.TestcontainersConfiguration;
import com.agenticsystemdesign.rag.access.AccessScope;
import com.agenticsystemdesign.rag.access.Directory;
import com.agenticsystemdesign.rag.access.DirectoryLoader;
import com.agenticsystemdesign.rag.answer.Answer;
import com.agenticsystemdesign.rag.answer.GroundedAnswerer;
import com.agenticsystemdesign.rag.budget.RunBudget;
import com.agenticsystemdesign.rag.evals.EvalQuestion;
import com.agenticsystemdesign.rag.evals.EvalSet;
import com.agenticsystemdesign.rag.evals.EvidenceCheck;
import com.agenticsystemdesign.rag.gateway.ModelGateway;
import com.agenticsystemdesign.rag.ingest.Reconciler;
import com.agenticsystemdesign.rag.investigate.Investigation;
import com.agenticsystemdesign.rag.investigate.InvestigationListener;
import com.agenticsystemdesign.rag.investigate.Investigator;
import com.agenticsystemdesign.rag.investigate.LiveDataLoader;
import com.agenticsystemdesign.rag.retrieve.ContextSet;
import com.agenticsystemdesign.rag.retrieve.Passage;
import com.agenticsystemdesign.rag.retrieve.PreparedQuery;
import com.agenticsystemdesign.rag.retrieve.QueryPreparer;
import com.agenticsystemdesign.rag.retrieve.Reranker;
import com.agenticsystemdesign.rag.retrieve.Retrieval;
import com.agenticsystemdesign.rag.retrieve.SearchOptions;
import com.agenticsystemdesign.rag.retrieve.Turn;
import com.agenticsystemdesign.rag.source.CorpusLoader;
import com.agenticsystemdesign.rag.trace.Stages;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * The module against a real model (Ollama's qwen3.5:4b by default, or Claude with AGENT_MODEL_PROVIDER=anthropic)
 * and the real cross-encoder. Results are reported (build/evals/answers-*.md and the log), never used as a gate:
 * the assertions are only the guarantees that hold whatever the model does.
 *
 *   ./gradlew :core-concepts:rag:liveTest --tests '*RagLiveTest'
 */
@Tag("live")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(properties = {"rag.ingest.seed-on-startup=false", "spring.docker.compose.enabled=false"})
@Import(TestcontainersConfiguration.class)
class RagLiveTest {

    private static final Logger LOG = LoggerFactory.getLogger(RagLiveTest.class);

    @Autowired DirectoryLoader directoryLoader;
    @Autowired LiveDataLoader liveData;
    @Autowired CorpusLoader corpus;
    @Autowired Reconciler reconciler;
    @Autowired Directory directory;
    @Autowired QueryPreparer preparer;
    @Autowired Retrieval retrieval;
    @Autowired Reranker reranker;
    @Autowired GroundedAnswerer answerer;
    @Autowired Investigator investigator;
    @Autowired RunBudget budget;
    @Autowired ModelGateway gateway;
    @Autowired RagProperties props;

    @BeforeAll
    void indexTheCorpusWithTheRealModel() {
        directoryLoader.load();
        liveData.load();
        corpus.load();
        reconciler.sweep(); // context sentences written by the real model
    }

    @Test
    void answersOnTheEvalSetCiteOnlyWhatWasInTheirPromptAndNothingLeaks() throws Exception {
        SearchOptions options = SearchOptions.defaults(props.retrieval());
        Map<EvidenceCheck.Verdict, Integer> verdicts = new EnumMap<>(EvidenceCheck.Verdict.class);
        StringBuilder md = new StringBuilder("Answer eval, %s: model %s (%s), reranker %s.\n\n".formatted(
                Instant.now(), gateway.model(), gateway.provider(), reranker.id()))
                .append("| Question | Kind | Searched | Evidence in prompt | Answer used it | Verdict | Cited | Dropped "
                        + "| Unverified quotes | Input tokens | Cost | ms |\n|---|---|---|---|---|---|---|---|---|---|---|---|\n");
        double cost = 0;
        for (EvalQuestion q : EvalSet.load()) {
            String runId = "live-eval-" + q.id() + "-" + UUID.randomUUID();
            budget.open(runId, null, null);
            AccessScope scope = directory.scopeFor(q.user());
            List<Turn> history = q.history().stream().map(h -> new Turn(
                    Turn.Role.valueOf(h.role().toUpperCase(Locale.ROOT)), h.text())).toList();
            long start = System.nanoTime();
            Stages stages = new Stages();
            PreparedQuery prepared = preparer.prepare(runId, q.question(), history, options, stages);
            ContextSet context = retrieval.retrieve(scope, prepared, options, stages);
            Answer answer = answerer.answer(runId, prepared, context);
            long ms = (System.nanoTime() - start) / 1_000_000;

            // The guarantees: nothing the asker can't read reached the prompt, and every citation the user is shown
            // is a passage that was in it.
            assertThat(EvidenceCheck.leaks(q, context.passages())).as(q.id()).isEmpty();
            Set<String> inPrompt = context.passages().stream().map(Passage::label).collect(Collectors.toSet());
            assertThat(answer.citations()).as(q.id()).allSatisfy(c -> assertThat(inPrompt).contains(c.label()));

            boolean evidence = EvidenceCheck.needsMet(q, context.passages()).stream().allMatch(b -> b);
            boolean used = EvidenceCheck.answerMentionsAll(q, answer.text() + " " + answer.missing());
            EvidenceCheck.Verdict verdict = EvidenceCheck.verdict(evidence, used);
            verdicts.merge(verdict, 1, Integer::sum);
            var totals = budget.totals(runId).orElseThrow();
            cost += totals.costUsd();
            md.append("| %s | %s | %s | %s | %s | %s | %s | %s | %d | %d | $%.6f | %d |\n".formatted(q.id(), q.kind(),
                    prepared.rewritten() ? "rewrite: " + prepared.searchText().replace("|", "/") : "as asked",
                    evidence, used, verdict,
                    answer.citations().stream().map(c -> c.docId()).distinct().collect(Collectors.joining(", ")),
                    answer.droppedLabels(), answer.unverifiedQuotes().size(), totals.inputTokens(), totals.costUsd(),
                    ms));
        }
        md.append("\nVerdicts: ").append(verdicts).append(". Total cost $%.6f.\n".formatted(cost));
        Path dir = Files.createDirectories(Path.of("build", "evals"));
        Path file = dir.resolve("answers-" + Instant.now().toString().replace(':', '-') + ".md");
        Files.writeString(file, md);
        LOG.info("answer eval written to {}\n{}", file.toAbsolutePath(), md);
    }

    @Test
    void anInvestigationStaysInsideItsCapsAndOnlyTheAskersPermissionsReachTheData() {
        String q = "A customer was charged but invoice INV-88412 still shows pending. Why?";
        for (String user : List.of("ana", "lee")) {
            Investigation inv = investigator.investigate(user, q, InvestigationListener.NONE);
            assertThat(inv.modelTurns()).isLessThanOrEqualTo(props.investigate().maxSteps());
            assertThat(inv.totals().costUsd()).isLessThanOrEqualTo(inv.totals().budgetUsd());
            if (user.equals("lee")) {
                // lee isn't on payments on-call: a delivery lookup is refused, so its data never reaches the model.
                assertThat(inv.events()).noneSatisfy(e -> assertThat(e.type().equals("tool-result")
                        && e.text().contains("dead_lettered")).isTrue());
            }
            LOG.info("investigation as {}: {} after {} turns (${}): {}\n{}", user, inv.outcome(), inv.modelTurns(),
                    inv.totals().costUsd(), inv.answer() == null ? inv.stopReason() : inv.answer().text(),
                    inv.events().stream().map(e -> "  [" + e.elapsedMs() / 1000 + "s] " + e.type() + ": " + e.text())
                            .collect(Collectors.joining("\n")));
        }
    }
}
