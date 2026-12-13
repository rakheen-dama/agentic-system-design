package com.agenticsystemdesign.rag.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.agenticsystemdesign.rag.RagTest;
import com.agenticsystemdesign.rag.source.CorpusLoader;
import com.agenticsystemdesign.rag.source.JdbcSourceWiki;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Components 1, 2 and 5: the index follows the wiki. Edits, shares and retirements arrive as webhooks carrying
 * only a document id; the reconciler reads the latest revision and publishes in one transaction.
 */
@RagTest
class FreshnessTest {

    @Autowired
    JdbcSourceWiki wiki;

    @Autowired
    CorpusLoader corpus;

    @Autowired
    Reconciler reconciler;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void emptyWikiAndIndex() {
        jdbc.sql("TRUNCATE source_documents, documents, doc_acl, builds, parents, chunks, embedding_cache, "
                + "context_cache").update();
    }

    @Test
    void anEditedRunbookIsSearchableAtItsNewRevisionAndUnchangedChunksAreNotEmbeddedAgain() {
        corpus.load("ledger-rollback"::equals);
        IngestReport first = reconciler.reconcile("ledger-rollback");
        assertThat(first.decision()).isEqualTo(PublishDecision.NEW_BUILD);
        Set<String> inputsBefore = embeddingInputs(first.buildId(), "%");
        Set<String> structuredBefore = embeddingInputs(first.buildId(), "structured");

        // Postmortem 2291's first action: say at the step itself when --skip-drain is unsafe.
        String body = wiki.latest("ledger-rollback").orElseThrow().body().replace(
                "If health checks are still failing two minutes after the rollback, run it again",
                "If health checks are still failing two minutes after the rollback and no migration is pending, "
                        + "run it again");
        assertThat(wiki.editBody("ledger-rollback", body)).isEqualTo(2);

        // The wiki's webhook only says "ledger-rollback changed"; the reconciler reads revision 2 itself.
        IngestReport second = reportFor("ledger-rollback", 2);
        assertThat(second.decision()).isEqualTo(PublishDecision.NEW_BUILD);
        assertThat(second.buildId()).isNotEqualTo(first.buildId());
        assertThat(jdbc.sql("SELECT indexed_revision FROM documents WHERE doc_id = 'ledger-rollback'")
                .query(Long.class).single()).isEqualTo(2);
        assertThat(jdbc.sql("SELECT text FROM chunks WHERE build_id = ? AND heading LIKE '%Standard rollback'")
                .param(second.buildId()).query(String.class).single()).contains("and no migration is pending");
        assertThat(rowsOfBuild(first.buildId())).as("the old build's rows").isZero();

        // Only inputs the edit changed were embedded: one structured chunk, plus the fixed windows it shifted.
        Set<String> inputsAfter = embeddingInputs(second.buildId(), "%");
        int changed = (int) inputsAfter.stream().filter(h -> !inputsBefore.contains(h)).count();
        assertThat(embeddingInputs(second.buildId(), "structured")).filteredOn(h -> !structuredBefore.contains(h))
                .hasSize(1);
        assertThat(second.embeddingsComputed()).isEqualTo(changed);
        assertThat(second.embeddingsReused()).isEqualTo(inputsAfter.size() - changed).isPositive();
    }

    @Test
    void retiringForgetsEveryRowSharingKeepsTheBuildAndAReplayedWebhookChangesNothing() {
        corpus.load("deploy-pipeline"::equals);
        IngestReport first = reconciler.reconcile("deploy-pipeline");
        List<Long> chunkIds = chunkIds(first.buildId());

        // Sharing is a new revision with the same content: new readers, same build, no chunk touched.
        wiki.setGroups("deploy-pipeline", Set.of("engineering", "contractors"));
        IngestReport shared = reportFor("deploy-pipeline", 2);
        assertThat(shared.decision()).isEqualTo(PublishDecision.ACL_ONLY);
        assertThat(shared.buildId()).isEqualTo(first.buildId());
        assertThat(shared.embeddingsComputed() + shared.embeddingsReused()).isZero();
        assertThat(chunkIds(first.buildId())).isEqualTo(chunkIds);
        assertThat(jdbc.sql("SELECT group_name FROM doc_acl WHERE doc_id = 'deploy-pipeline'").query(String.class)
                .list()).containsExactlyInAnyOrder("engineering", "contractors");

        // A replayed webhook for a revision already indexed finds nothing to do.
        String before = snapshot("deploy-pipeline");
        assertThat(reconciler.reconcile("deploy-pipeline").decision()).isEqualTo(PublishDecision.NOTHING);
        assertThat(snapshot("deploy-pipeline")).isEqualTo(before);

        // Retiring leaves a tombstone and nothing anyone could retrieve.
        wiki.retire("deploy-pipeline");
        assertThat(reportFor("deploy-pipeline", 3).decision()).isEqualTo(PublishDecision.RETIRE);
        assertThat(jdbc.sql("SELECT build_id IS NULL FROM documents WHERE doc_id = 'deploy-pipeline'")
                .query(Boolean.class).single()).isTrue();
        assertThat(jdbc.sql("""
                        SELECT (SELECT count(*) FROM builds WHERE doc_id = 'deploy-pipeline')
                             + (SELECT count(*) FROM chunks WHERE doc_id = 'deploy-pipeline')
                             + (SELECT count(*) FROM parents p JOIN builds b USING (build_id)
                                WHERE b.doc_id = 'deploy-pipeline')
                             + (SELECT count(*) FROM doc_acl WHERE doc_id = 'deploy-pipeline')""")
                .query(Long.class).single()).isZero();
    }

    /** Waits for the reconcile the wiki's webhook started. */
    private IngestReport reportFor(String docId, long revision) {
        return await().atMost(Duration.ofSeconds(30))
                .until(() -> reconciler.lastReport(docId).filter(r -> r.sourceRevision() == revision).orElse(null),
                        r -> r != null);
    }

    private Set<String> embeddingInputs(long buildId, String scheme) {
        return Set.copyOf(jdbc.sql("SELECT embedding_input_hash FROM chunks WHERE build_id = ? AND scheme LIKE ?")
                .params(buildId, scheme).query(String.class).list());
    }

    private List<Long> chunkIds(long buildId) {
        return jdbc.sql("SELECT chunk_id FROM chunks WHERE build_id = ? ORDER BY chunk_id").param(buildId)
                .query(Long.class).list();
    }

    private long rowsOfBuild(long buildId) {
        return jdbc.sql("""
                        SELECT (SELECT count(*) FROM builds WHERE build_id = :b) + (SELECT count(*) FROM parents
                        WHERE build_id = :b) + (SELECT count(*) FROM chunks WHERE build_id = :b)""")
                .param("b", buildId).query(Long.class).single();
    }

    /** Everything a replayed webhook could have touched, as one string. */
    private String snapshot(String docId) {
        return jdbc.sql("""
                        SELECT d.indexed_revision || '/' || d.build_id || '/' || d.published_at
                               || '/' || (SELECT string_agg(group_name, ',' ORDER BY group_name) FROM doc_acl
                                          WHERE doc_id = d.doc_id)
                               || '/' || (SELECT string_agg(chunk_id::text, ',' ORDER BY chunk_id) FROM chunks
                                          WHERE build_id = d.build_id)
                        FROM documents d WHERE d.doc_id = ?""")
                .param(docId).query(String.class).single();
    }
}
