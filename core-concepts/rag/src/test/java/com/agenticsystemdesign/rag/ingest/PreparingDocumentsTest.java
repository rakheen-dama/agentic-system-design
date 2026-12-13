package com.agenticsystemdesign.rag.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import com.agenticsystemdesign.rag.RagTest;
import com.agenticsystemdesign.rag.embed.Embedder;
import com.agenticsystemdesign.rag.gateway.ModelAdapter;
import com.agenticsystemdesign.rag.gateway.ModelRequest;
import com.agenticsystemdesign.rag.gateway.ScriptedModel;
import com.agenticsystemdesign.rag.source.CorpusLoader;
import com.agenticsystemdesign.rag.source.JdbcSourceWiki;
import com.agenticsystemdesign.rag.source.SourceDocument;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Components 3 and 4: how a document is cut, and what a chunk carries into search besides its own words. */
@RagTest
class PreparingDocumentsTest {

    // The sizes in application.yaml (rag.ingest).
    static final int CHILD_MAX = 220;
    static final int PARENT_MAX = 900;
    static final int FIXED_TOKENS = 184;
    static final int FIXED_OVERLAP = 24;

    static final String STEP = "run it again with `--skip-drain`, which skips the graceful drain";
    static final String WARNING = "Never pass `--skip-drain` while a schema migration is pending";

    @Autowired
    Embedder embedder;

    @Autowired
    ModelAdapter adapter;

    @Autowired
    CorpusLoader corpus;

    @Autowired
    JdbcSourceWiki wiki;

    @Autowired
    Reconciler reconciler;

    @Autowired
    Indexer indexer;

    @Autowired
    JdbcClient jdbc;

    ScriptedModel model;

    @BeforeEach
    void emptyWikiAndIndex() {
        model = (ScriptedModel) adapter;
        model.reset();
        jdbc.sql("TRUNCATE source_documents, documents, doc_acl, builds, parents, chunks, embedding_cache, "
                + "context_cache").update();
    }

    @Test
    void fixedSizeChunksSplitTheRollbackFromItsWarningAndParentSectionsKeepThemTogether() {
        SourceDocument runbook = CorpusLoader.read("ledger-rollback");
        var structured = new StructureAwareChunker(embedder::countTokens, CHILD_MAX, PARENT_MAX).split(runbook);
        var fixed = new FixedSizeChunker(embedder::countTokens, FIXED_TOKENS, FIXED_OVERLAP).split(runbook);

        // Fixed windows cut where the count runs out. The window a rollback question finds holds the steps and
        // the --skip-drain retry, and not the warning, which lands in a later window.
        ParentSection stepsWindow = fixed.parents().stream()
                .filter(p -> p.text().contains("shipctl rollback --service ledger") && p.text().contains(STEP))
                .findFirst().orElseThrow();
        assertThat(stepsWindow.text()).doesNotContain(WARNING);
        assertThat(fixed.parents()).anySatisfy(p -> {
            assertThat(p.ordinal()).isGreaterThan(stepsWindow.ordinal());
            assertThat(p.text()).contains(WARNING);
        });

        // Structure-aware: the step and the warning are separate chunks, but the step's parent holds both.
        ChildChunk step = structured.chunks().stream().filter(c -> c.text().contains(STEP)).findFirst().orElseThrow();
        assertThat(step.heading()).isEqualTo("Ledger deploy rollback > Standard rollback");
        assertThat(step.text()).doesNotContain(WARNING);
        assertThat(structured.parents().get(step.parentOrdinal()).text()).contains(STEP, WARNING);
        assertThat(structured.parents()).hasSize(1);
        assertThat(structured.chunks()).allSatisfy(c -> assertThat(c.tokens()).isLessThanOrEqualTo(CHILD_MAX));

        // Every embedding input in the corpus fits the embedder, even with the longest context sentence allowed.
        String longestContext = "ledger ".repeat(Contextualizer.MAX_CONTEXT_TOKENS).strip();
        for (SourceDocument doc : CorpusLoader.corpus()) {
            for (Chunker chunker : List.of(
                    new StructureAwareChunker(embedder::countTokens, CHILD_MAX, PARENT_MAX),
                    new FixedSizeChunker(embedder::countTokens, FIXED_TOKENS, FIXED_OVERLAP))) {
                for (ChildChunk c : chunker.split(doc).chunks()) {
                    assertThatCode(() -> EmbeddingInput.of(doc.title(), c.heading(), longestContext, c.text(),
                            embedder::countTokens, embedder.maxInputTokens())).doesNotThrowAnyException();
                }
            }
        }
    }

    @Test
    void aPostmortemTimelineIsFoundForLedgerIncidentsOnceItsContextIsAdded() {
        model.respondWith(request -> ScriptedModel.reply(
                "From Postmortem 2291, on the 4 November ledger service rollback that dropped journal writes."));
        corpus.load("pm-2291"::equals);
        IngestReport report = reconciler.reconcile("pm-2291");

        // One call per structured chunk: instruction and whole document first (shared), the chunk last.
        List<ModelRequest> calls = model.received();
        assertThat(calls).hasSize(report.structuredChunks()).hasSize(report.contextsComputed());
        assertThat(calls).allSatisfy(call -> {
            assertThat(call.messages().subList(0, 2)).isEqualTo(calls.getFirst().messages().subList(0, 2));
            assertThat(call.think()).isFalse();
            assertThat(call.temperature()).isZero();
        });
        assertThat(calls.get(1).messages().getLast().content()).startsWith("<chunk").isNotEqualTo(
                calls.get(0).messages().getLast().content());
        assertThat(report.cachedPromptTokens()).as("the document prefix, served from cache").isPositive();

        // The timeline never names the service; its context sentence does, and BM25 searches both fields.
        assertThat(headingsMatching("text", report.buildId())).doesNotContain("Postmortem 2291 > Timeline");
        assertThat(headingsMatching("context", report.buildId())).contains("Postmortem 2291 > Timeline");

        // The same content again (a sweep after a crash before publish): every sentence comes from the cache.
        PreparedBuild again = indexer.prepare(wiki.latest("pm-2291").orElseThrow());
        assertThat(again.work().contextsReused()).isEqualTo(report.structuredChunks());
        assertThat(again.work().contextsComputed()).isZero();
        assertThat(again.work().embeddingsComputed()).isZero();
        assertThat(model.received()).hasSize(calls.size());
    }

    private List<String> headingsMatching(String field, long buildId) {
        return jdbc.sql("SELECT heading FROM chunks WHERE build_id = ? AND scheme = 'structured' AND "
                        + field + " ||| 'ledger'")
                .param(buildId).query(String.class).list();
    }
}
