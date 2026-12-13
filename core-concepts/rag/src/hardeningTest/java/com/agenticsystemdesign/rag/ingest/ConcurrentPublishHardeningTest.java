package com.agenticsystemdesign.rag.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.rag.RagTest;
import com.agenticsystemdesign.rag.source.CorpusLoader;
import com.agenticsystemdesign.rag.source.JdbcSourceWiki;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Two reconciles of the same document racing to publish (a webhook and a sweep, or two replicas). The slow work is
 * done first; the races are constructed at the publish step, where the compare-and-set decides.
 */
@RagTest
class ConcurrentPublishHardeningTest {

    static final String DOC = "ledger-rollback";

    @Autowired
    CorpusLoader corpus;

    @Autowired
    JdbcSourceWiki wiki;

    @Autowired
    Indexer indexer;

    @Autowired
    BuildPublisher publisher;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void emptyWikiAndIndex() {
        jdbc.sql("TRUNCATE source_documents, documents, doc_acl, builds, parents, chunks").update();
        corpus.load(DOC::equals);
    }

    @Test
    void aSlowReconcileOfAnOlderRevisionNeverReplacesTheNewerBuild() {
        PreparedBuild stale = indexer.prepare(wiki.latest(DOC).orElseThrow()); // revision 1, about to publish
        editWithoutWebhook(" Edit one.");
        Optional<Long> newer = publisher.publish(indexer.prepare(wiki.latest(DOC).orElseThrow()));

        assertThat(publisher.publish(stale)).as("the stale publish").isEmpty();
        assertOneBuildLive(newer.orElseThrow(), 2);
    }

    @Test
    void twoPublishesReleasedTogetherLeaveOneBuildAtTheHighestRevision() throws Exception {
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            for (int round = 1; round <= 10; round++) {
                editWithoutWebhook(" Round " + round + ", older.");
                PreparedBuild older = indexer.prepare(wiki.latest(DOC).orElseThrow());
                editWithoutWebhook(" Round " + round + ", newer.");
                PreparedBuild newer = indexer.prepare(wiki.latest(DOC).orElseThrow());

                CountDownLatch go = new CountDownLatch(1);
                Future<Optional<Long>> a = pool.submit(() -> { go.await(); return publisher.publish(older); });
                Future<Optional<Long>> b = pool.submit(() -> { go.await(); return publisher.publish(newer); });
                go.countDown();

                Optional<Long> newerId = b.get();
                a.get();
                assertThat(newerId).as("round %d: the newer publish", round).isPresent();
                assertOneBuildLive(newerId.orElseThrow(), newer.doc().revision());
            }
        }
    }

    /** A wiki edit whose webhook hasn't arrived: the source is ahead and nothing has reconciled it yet. */
    private void editWithoutWebhook(String appended) {
        jdbc.sql("UPDATE source_documents SET body = body || ?, revision = revision + 1 WHERE doc_id = ?")
                .params(appended, DOC).update();
    }

    private void assertOneBuildLive(long buildId, long revision) {
        assertThat(jdbc.sql("SELECT indexed_revision, build_id FROM documents WHERE doc_id = ?").param(DOC)
                .query((rs, n) -> List.of(rs.getLong(1), rs.getLong(2))).single()).containsExactly(revision, buildId);
        assertThat(jdbc.sql("SELECT build_id FROM builds WHERE doc_id = ?").param(DOC).query(Long.class).list())
                .containsExactly(buildId);
        assertThat(jdbc.sql("SELECT DISTINCT build_id FROM chunks WHERE doc_id = ?").param(DOC).query(Long.class)
                .list()).containsExactly(buildId);
    }
}
