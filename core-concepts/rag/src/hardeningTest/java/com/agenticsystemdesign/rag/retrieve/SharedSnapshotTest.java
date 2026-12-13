package com.agenticsystemdesign.rag.retrieve;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.rag.access.AccessScope;
import com.agenticsystemdesign.rag.ingest.Scheme;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * The guard behind "one snapshot per question": a publish that commits after the first connection's snapshot,
 * before the second connection has run anything, is invisible to both searches and to the parent fetch, even
 * though it deleted the rows they read.
 */
class SharedSnapshotTest extends IndexedCorpusTest {

    static final String QUESTION = "Is it safe to skip the drain when rolling back the ledger?";

    @Autowired
    DataSource dataSource;

    @Test
    void aPublishCommittedBetweenTheTwoConnectionsIsInvisibleToBothSearchesAndToTheParentFetch() {
        AccessScope sam = directory.scopeFor("sam");
        SearchOptions options = defaults();
        float[] vector = embedder.embedQuery(QUESTION);
        ChunkSearch search = new ChunkSearch();
        long oldBuild = index.liveBuild("ledger-rollback");
        AtomicLong newBuild = new AtomicLong();

        // The publish commits on a third connection after A exported its snapshot and before B adopts it: inserts
        // the new build, moves documents, deletes the old build's rows.
        try (SharedSnapshot snapshot = SharedSnapshot.open(dataSource, () -> newBuild.set(
                index.publish("ledger-rollback", body -> body + "\n\nReviewed after PM-2291.")))) {
            List<Candidate> keyword = search.keyword(snapshot.first(), sam, QUESTION, options);
            List<Candidate> nearest = search.vector(snapshot.second(), sam, vector, options);

            List<Candidate> runbook = new ArrayList<>(keyword);
            runbook.addAll(nearest);
            runbook.removeIf(c -> !c.docId().equals("ledger-rollback"));
            assertThat(keyword).anyMatch(c -> c.docId().equals("ledger-rollback"));
            assertThat(nearest).anyMatch(c -> c.docId().equals("ledger-rollback"));
            assertThat(runbook).allMatch(c -> c.buildId() == oldBuild);

            Set<ParentKey> keys = runbook.stream().map(ParentKey::of).collect(Collectors.toSet());
            Map<ParentKey, ParentKey.Text> parents = search.parents(snapshot.first(), Scheme.STRUCTURED, keys);
            assertThat(parents.keySet()).isEqualTo(keys); // deleted outside, still here

            assertThat(snapshot.second().sql("SHOW transaction_isolation").query(String.class).single())
                    .isEqualTo("repeatable read");
            assertThat(snapshot.second().sql("SHOW transaction_read_only").query(String.class).single())
                    .isEqualTo("on");
        }

        assertThat(jdbc.sql("SELECT count(*) FROM chunks WHERE build_id = ?").param(oldBuild).query(Long.class)
                .single()).isZero();
        try (SharedSnapshot next = SharedSnapshot.open(dataSource)) {
            assertThat(search.vector(next.second(), sam, vector, options))
                    .filteredOn(c -> c.docId().equals("ledger-rollback")).isNotEmpty()
                    .allMatch(c -> c.buildId() == newBuild.get());
        }
    }
}
