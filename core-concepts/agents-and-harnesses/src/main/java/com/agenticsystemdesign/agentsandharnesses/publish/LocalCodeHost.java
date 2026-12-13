package com.agenticsystemdesign.agentsandharnesses.publish;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.contracts.CodeHost;
import com.agenticsystemdesign.agentsandharnesses.contracts.CodeRevision;
import com.agenticsystemdesign.agentsandharnesses.contracts.PublishRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.PublishResult;
import com.agenticsystemdesign.agentsandharnesses.contracts.SnapshotHash;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.SortedMap;
import java.util.TreeMap;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The code host, on Postgres: immutable revisions, and branches that move only by compare-and-set on their head.
 *
 * <p><b>Guarantee:</b> a change is published at most once per idempotency key, and only onto the head it was approved
 * on. Both come from structure, in one transaction: the {@code publications} primary key admits one row per key (a
 * concurrent insert with the same key waits for the first and then finds it), and {@code update branches ... where
 * head = expectedHead} moves the branch only from the approved base. The publication row is claimed first, so a
 * retry after a commit finds its own publication even when the branch has moved on since. No locks, no pre-checks.
 *
 * <p>Production stand-in for GitHub: push to a deterministic branch {@code agent/{run}-{hash8}} (a second push of the
 * same key finds the branch already there) and open or merge the pull request with the expected head SHA, which
 * GitHub refuses if the base has moved.
 */
@Component
public class LocalCodeHost implements CodeHost, SmartInitializingSingleton {

    /** The first revision: the workspace template, seeded at startup. */
    public static final String FIRST_REVISION = "r1";

    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;
    private final String destination;

    public LocalCodeHost(JdbcClient jdbc, PlatformTransactionManager transactionManager, AgentProperties properties) {
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(transactionManager); // READ COMMITTED: Postgres' default
        this.destination = properties.approval().destination();
    }

    /** After Flyway and every bean, before the workers start polling. */
    @Override
    public void afterSingletonsInstantiated() {
        seed();
    }

    /** {@code r1} from {@code workspace-template/} and the destination branch on it. Idempotent: a restart changes nothing. */
    public void seed() {
        transactions.executeWithoutResult(status -> {
            jdbc.sql("""
                    insert into code_revisions (id, parent, files, message, author)
                    values (:id, null, cast(:files as jsonb), 'Import the shop', 'seed')
                    on conflict (id) do nothing""")
                    .param("id", FIRST_REVISION).param("files", Json.write(template())).update();
            jdbc.sql("insert into branches (name, head) values (:name, :head) on conflict (name) do nothing")
                    .param("name", destination).param("head", FIRST_REVISION).update();
        });
    }

    @Override
    public CodeRevision revision(String id) {
        return jdbc.sql("select id, parent, files::text as files from code_revisions where id = :id")
                .param("id", id)
                .query((rs, row) -> new CodeRevision(rs.getString("id"), rs.getString("parent"),
                        Json.tree(rs.getString("files"))))
                .optional().orElseThrow(() -> new NoSuchElementException("no revision " + id));
    }

    @Override
    public String head(String branch) {
        return jdbc.sql("select head from branches where name = :name").param("name", branch)
                .query(String.class).optional().orElseThrow(() -> new NoSuchElementException("no branch " + branch));
    }

    @Override
    public PublishResult publish(PublishRequest request) {
        return transactions.execute(status -> {
            String revision = saveRevision(request.expectedHead(), request.files(), request.message(),
                    "agent, approved by " + request.approvedBy());
            int claimed = jdbc.sql("""
                    insert into publications (idempotency_key, run_id, snapshot_hash, branch, base_revision,
                                              revision, approved_by)
                    values (:key, :runId, :hash, :branch, :base, :revision, :approvedBy)
                    on conflict (idempotency_key) do nothing""")
                    .param("key", request.idempotencyKey())
                    .param("runId", runIdOf(request.idempotencyKey()))
                    .param("hash", request.snapshotHash())
                    .param("branch", request.branch())
                    .param("base", request.expectedHead())
                    .param("revision", revision)
                    .param("approvedBy", request.approvedBy())
                    .update();
            if (claimed == 0) {
                return new PublishResult(PublishResult.Kind.ALREADY_PUBLISHED, publishedRevision(request),
                        head(request.branch()));
            }
            if (!moveHead(request.branch(), request.expectedHead(), revision)) {
                status.setRollbackOnly(); // the publication row goes too: nothing was published
                return new PublishResult(PublishResult.Kind.BASE_MOVED, null, head(request.branch()));
            }
            return new PublishResult(PublishResult.Kind.PUBLISHED, revision, revision);
        });
    }

    /**
     * Someone else's commit straight onto a branch (the demo's teammate merge), with the same compare-and-set.
     *
     * @return the new head, or empty if the branch was no longer at {@code expectedHead}
     */
    public Optional<String> commit(String branch, String expectedHead, Map<String, String> files, String message,
                                   String author) {
        return transactions.execute(status -> {
            String revision = saveRevision(expectedHead, files, message, author);
            if (!moveHead(branch, expectedHead, revision)) {
                status.setRollbackOnly();
                return Optional.<String>empty();
            }
            return Optional.of(revision);
        });
    }

    /**
     * A new branch at {@code revision} (the task suite's scratch branch per eval run). Idempotent: an existing branch
     * is left where it is.
     */
    public void createBranch(String name, String revision) {
        jdbc.sql("insert into branches (name, head) values (:name, :head) on conflict (name) do nothing")
                .param("name", name).param("head", revision).update();
    }

    /** Content-addressed, like a git commit: the same tree on the same parent is the same revision. */
    private String saveRevision(String parent, Map<String, String> files, String message, String author) {
        SortedMap<String, String> tree = new TreeMap<>(files);
        String id = "r-" + SnapshotHash.of(parent, tree).substring(0, 16);
        jdbc.sql("""
                insert into code_revisions (id, parent, files, message, author)
                values (:id, :parent, cast(:files as jsonb), :message, :author)
                on conflict (id) do nothing""")
                .param("id", id).param("parent", parent).param("files", Json.write(tree))
                .param("message", message).param("author", author)
                .update();
        return id;
    }

    /** The compare-and-set: one row moves only if the head is still the one expected. */
    private boolean moveHead(String branch, String expectedHead, String revision) {
        return jdbc.sql("update branches set head = :revision, updated_at = now() where name = :name and head = :expected")
                .param("revision", revision).param("name", branch).param("expected", expectedHead)
                .update() == 1;
    }

    private String publishedRevision(PublishRequest request) {
        return jdbc.sql("select revision from publications where idempotency_key = :key")
                .param("key", request.idempotencyKey()).query(String.class).single();
    }

    private static String runIdOf(String idempotencyKey) {
        int colon = idempotencyKey.lastIndexOf(':');
        return colon < 0 ? idempotencyKey : idempotencyKey.substring(0, colon);
    }

    private static SortedMap<String, String> template() {
        String root = "workspace-template/";
        SortedMap<String, String> files = new TreeMap<>();
        try {
            for (Resource resource : new PathMatchingResourcePatternResolver().getResources("classpath:" + root + "**")) {
                String uri = resource.getURI().toString();
                if (resource.isReadable() && !uri.endsWith("/")) {
                    files.put(uri.substring(uri.lastIndexOf(root) + root.length()),
                            resource.getContentAsString(StandardCharsets.UTF_8));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        if (files.isEmpty()) {
            throw new IllegalStateException("no files under classpath:" + root);
        }
        return files;
    }
}
