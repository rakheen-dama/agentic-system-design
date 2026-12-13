package com.agenticsystemdesign.agentsandharnesses.publish;

import com.agenticsystemdesign.agentsandharnesses.contracts.CodeHost;
import com.agenticsystemdesign.agentsandharnesses.contracts.Snapshot;
import com.agenticsystemdesign.agentsandharnesses.contracts.SnapshotHash;
import com.agenticsystemdesign.agentsandharnesses.contracts.WorkspaceRef;
import com.agenticsystemdesign.agentsandharnesses.tools.PathGuard;
import com.agenticsystemdesign.agentsandharnesses.tools.WorkspaceTrees;
import java.util.HashMap;
import java.util.Locale;
import java.util.NoSuchElementException;
import java.util.SortedMap;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Freezes a workspace into a snapshot: the tree, its hash ({@link SnapshotHash}) and the diff against the base.
 *
 * <p><b>Guarantee:</b> the same workspace always gives the same hash, and a hash names exactly one tree. The tree is
 * derived state ({@link WorkspaceTrees}: base + recorded edits), the hash covers the base and every byte of every
 * path, and the row is keyed by that hash, so freezing again (a retried activity, another worker) stores nothing new.
 * What the verifier checks, what the maintainer approves and what gets published are read back by the same hash.
 */
@Component
public class SnapshotStore {

    private final WorkspaceTrees trees;
    private final CodeHost codeHost;
    private final JdbcClient jdbc;

    public SnapshotStore(WorkspaceTrees trees, CodeHost codeHost, JdbcClient jdbc) {
        this.trees = trees;
        this.codeHost = codeHost;
        this.jdbc = jdbc;
    }

    /**
     * @throws IllegalArgumentException if a path in the tree isn't {@linkplain PathGuard#isPlainPath plain}: a newline
     *                                  or an invisible character in a path could forge or disguise the diff a
     *                                  maintainer approves; or if two paths differ only in case: on a
     *                                  case-insensitive disk they are one file, so what is checked or checked out
     *                                  wouldn't be what was approved. Such a tree is never frozen (a harness bug:
     *                                  edits are only recorded at plain paths, never beside a case twin)
     */
    public Snapshot freeze(String runId, WorkspaceRef workspace) {
        SortedMap<String, String> tree = trees.tree(workspace);
        var byFoldedCase = new HashMap<String, String>();
        for (String path : tree.keySet()) {
            if (!PathGuard.isPlainPath(path)) {
                throw new IllegalArgumentException("the workspace holds a path that isn't plain: "
                        + PathGuard.shown(path));
            }
            String twin = byFoldedCase.putIfAbsent(path.toLowerCase(Locale.ROOT), path);
            if (twin != null) {
                throw new IllegalArgumentException("the workspace holds two paths that differ only in case: " + twin
                        + " and " + path);
            }
        }
        String hash = SnapshotHash.of(workspace.baseRevision(), tree);
        String diff = UnifiedDiff.between(codeHost.revision(workspace.baseRevision()).files(), tree);
        jdbc.sql("""
                insert into snapshots (hash, run_id, base_revision, edit_count, files, diff)
                values (:hash, :runId, :base, :editCount, cast(:files as jsonb), :diff)
                on conflict (hash) do nothing""")
                .param("hash", hash).param("runId", runId).param("base", workspace.baseRevision())
                .param("editCount", workspace.editCount()).param("files", Json.write(tree)).param("diff", diff)
                .update();
        return new Snapshot(hash, workspace.baseRevision(), workspace.editCount(), diff);
    }

    /** The frozen tree, sorted by path. */
    public SortedMap<String, String> files(String hash) {
        return jdbc.sql("select files::text from snapshots where hash = :hash").param("hash", hash)
                .query(String.class).optional().map(Json::tree)
                .orElseThrow(() -> new NoSuchElementException("no snapshot " + hash));
    }
}
