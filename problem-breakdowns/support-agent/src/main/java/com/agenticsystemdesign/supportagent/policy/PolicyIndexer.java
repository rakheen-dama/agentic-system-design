package com.agenticsystemdesign.supportagent.policy;

import com.agenticsystemdesign.supportagent.policy.PassageSplitter.Section;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Derives the search index ({@code policy_passages}) from the policy store. Guarantee: every published version
 * becomes searchable, and the index never says anything the store doesn't.
 *
 * <p>What makes it hold: it is level-triggered. {@link #indexMissing()} looks for versions that have no passages yet,
 * whatever the reason (just published, a crash mid-run, a fresh database), and indexes each one in its own
 * transaction, so a version is either fully searchable or not at all. Versions are immutable, so their passages are
 * only ever inserted, never updated: a policy change is a new version with new passages. Two indexers racing on one
 * version derive the same rows, and {@code on conflict do nothing} keeps the first.
 */
@Component
@Order(1) // after WorldSeeder has published the policies
public class PolicyIndexer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(PolicyIndexer.class);

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final Embedder embedder;

    PolicyIndexer(JdbcClient jdbc, TransactionTemplate tx, Embedder embedder) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.embedder = embedder;
    }

    @Override
    public void run(ApplicationArguments args) {
        indexMissing();
    }

    private record Unindexed(String policyId, int version, String title, String body) { }

    /** Publishing a version indexes it: the index follows the store, after the version's insert has committed. */
    @org.springframework.transaction.event.TransactionalEventListener(fallbackExecution = true)
    void onPublished(JdbcPolicyCatalog.Published published) {
        indexMissing();
    }

    /** Indexes every policy version that has no passages yet. @return how many versions it indexed */
    public int indexMissing() {
        long started = System.nanoTime();
        List<Unindexed> missing = jdbc.sql("""
                        select policy_id, version, title, body from policies p
                        where not exists (select 1 from policy_passages pp
                                          where pp.policy_id = p.policy_id and pp.version = p.version)
                        order by policy_id, version""")
                .query(Unindexed.class).list();
        missing.forEach(this::index);
        if (!missing.isEmpty()) {
            log.info("indexed {} policy versions in {} ms", missing.size(), (System.nanoTime() - started) / 1_000_000);
        }
        return missing.size();
    }

    private void index(Unindexed policy) {
        List<Section> sections = PassageSplitter.split(policy.body());
        // Embed before the transaction opens: the model is the slow part, and no lock waits on it.
        List<String> vectors = sections.stream()
                .map(s -> Embedder.literal(embedder.embedPassage(policy.title(), s.heading(), s.text())))
                .toList();
        tx.executeWithoutResult(status -> {
            for (int i = 0; i < sections.size(); i++) {
                Section s = sections.get(i);
                jdbc.sql("""
                                insert into policy_passages (passage_id, policy_id, version, ordinal, heading, text,
                                                             embedding)
                                values (:id, :policy, :version, :ordinal, :heading, :text, cast(:embedding as vector))
                                on conflict do nothing""")
                        .param("id", policy.policyId() + "/v" + policy.version() + "/" + s.ordinal())
                        .param("policy", policy.policyId()).param("version", policy.version())
                        .param("ordinal", s.ordinal()).param("heading", s.heading()).param("text", s.text())
                        .param("embedding", vectors.get(i))
                        .update();
            }
        });
    }
}
