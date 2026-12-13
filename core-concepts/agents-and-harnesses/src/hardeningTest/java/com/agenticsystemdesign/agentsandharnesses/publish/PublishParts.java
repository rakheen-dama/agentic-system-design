package com.agenticsystemdesign.agentsandharnesses.publish;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.contracts.CodeHost;
import com.agenticsystemdesign.agentsandharnesses.contracts.Proposal;
import com.agenticsystemdesign.agentsandharnesses.contracts.Verdict;
import com.agenticsystemdesign.agentsandharnesses.contracts.WorkspaceRef;
import com.agenticsystemdesign.agentsandharnesses.tools.WorkspaceTrees;
import com.zaxxer.hikari.HikariDataSource;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * The publish package wired by hand on a real Postgres (compose.yaml's image, Flyway V1), with a stand-in for the
 * tools package's {@link WorkspaceTrees}. One container per test JVM; {@link #fresh()} empties the tables and seeds
 * {@code r1} again.
 */
final class PublishParts {

    static final String DESTINATION = "shop/fixes";
    static final Verdict VERIFIED = new Verdict(Verdict.Kind.VERIFIED, 12, 0, 0, "12 checks run, 0 failed");

    private static HikariDataSource dataSource;

    final JdbcClient jdbc;
    final AgentProperties properties;
    final LocalCodeHost codeHost;
    final ReplayingTrees trees;
    final SnapshotStore snapshots;
    final Proposals proposals;
    final ChangeActivitiesImpl changes;

    private PublishParts(HikariDataSource dataSource) {
        var transactions = new JdbcTransactionManager(dataSource);
        jdbc = JdbcClient.create(dataSource);
        properties = new AgentProperties(null, null, null, null, 0.5, null, null, null, null, null, null, null, null,
                null, null, new AgentProperties.Approval(Duration.ofDays(7), DESTINATION),
                new AgentProperties.People(List.of("ana"), List.of("tom"), "suite-bot"), null, null);
        codeHost = new LocalCodeHost(jdbc, transactions, properties);
        trees = new ReplayingTrees(codeHost);
        snapshots = new SnapshotStore(trees, codeHost, jdbc);
        proposals = new Proposals(jdbc, transactions);
        changes = new ChangeActivitiesImpl(snapshots, proposals, codeHost, trees);
    }

    static synchronized PublishParts fresh() {
        if (dataSource == null) {
            var postgres = new PostgreSQLContainer(DockerImageName.parse("postgres:18.7-alpine"))
                    .withDatabaseName("harness").withUsername("harness").withPassword("harness");
            postgres.start();
            Flyway.configure().dataSource(postgres.getJdbcUrl(), "harness", "harness").load().migrate();
            dataSource = new HikariDataSource();
            dataSource.setJdbcUrl(postgres.getJdbcUrl());
            dataSource.setUsername("harness");
            dataSource.setPassword("harness");
            dataSource.setMaximumPoolSize(16);
        }
        var parts = new PublishParts(dataSource);
        parts.jdbc.sql("truncate publications, proposals, snapshots, branches, code_revisions cascade").update();
        parts.codeHost.seed();
        return parts;
    }

    /** Records an edit for {@code runId} and returns the workspace that includes it. */
    WorkspaceRef edit(String runId, String baseRevision, String path, String oldText, String newText) {
        int count = trees.record(runId, new ReplayingTrees.Edit(path, oldText, newText));
        return new WorkspaceRef(runId, baseRevision, count);
    }

    Proposal propose(String runId, WorkspaceRef workspace) {
        var snapshot = changes.snapshot(runId, workspace);
        var proposal = new Proposal(runId, snapshot.hash(), snapshot.baseRevision(), DESTINATION, VERIFIED);
        changes.saveProposal(proposal);
        return proposal;
    }

    int count(String sql) {
        return jdbc.sql(sql).query(Integer.class).single();
    }

    /**
     * Stand-in for the tools package: the base revision's files with the run's edits replayed in order. An edit
     * replaces {@code oldText} (WRITE when null), or deletes the file when {@code newText} is null; text that is no
     * longer on the base is a conflict, as in the real workspace.
     */
    static final class ReplayingTrees implements WorkspaceTrees {

        record Edit(String path, String oldText, String newText) { }

        private final CodeHost codeHost;
        private final Map<String, List<Edit>> edits = new ConcurrentHashMap<>();

        ReplayingTrees(CodeHost codeHost) {
            this.codeHost = codeHost;
        }

        int record(String runId, Edit edit) {
            List<Edit> runEdits = edits.computeIfAbsent(runId, id -> new ArrayList<>());
            runEdits.add(edit);
            return runEdits.size();
        }

        @Override
        public SortedMap<String, String> tree(WorkspaceRef ref) {
            SortedMap<String, String> files = new TreeMap<>(codeHost.revision(ref.baseRevision()).files());
            List<Edit> runEdits = edits.getOrDefault(ref.editsRunId(), List.of());
            for (int seq = 0; seq < ref.editCount(); seq++) {
                Edit edit = runEdits.get(seq);
                String content = files.get(edit.path());
                if (edit.newText() == null) {
                    files.remove(edit.path());
                } else if (edit.oldText() == null) {
                    files.put(edit.path(), edit.newText());
                } else if (content == null || !content.contains(edit.oldText())) {
                    throw new EditConflictException("edit " + seq + " on " + edit.path()
                            + ": the text it replaces is not on " + ref.baseRevision());
                } else {
                    files.put(edit.path(), content.replace(edit.oldText(), edit.newText()));
                }
            }
            return files;
        }
    }
}
