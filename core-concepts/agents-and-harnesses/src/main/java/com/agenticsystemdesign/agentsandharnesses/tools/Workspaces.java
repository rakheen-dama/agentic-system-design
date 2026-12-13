package com.agenticsystemdesign.agentsandharnesses.tools;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.contracts.CodeHost;
import com.agenticsystemdesign.agentsandharnesses.contracts.WorkspaceRef;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Collections;
import java.util.Comparator;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Guarantee: the workspace is derived state. A {@link WorkspaceRef} names a tree (the base revision from the code
 * host plus the run's first {@code editCount} recorded edits, replayed in order), and any worker computes the same
 * tree from it. Nothing about a workspace lives on a worker's disk between calls.
 *
 * <p>{@link #materialise} writes that tree into a fresh folder for one activity, and deletes it afterwards:
 * <pre>
 *   {agent.workspace.root}/{run}-{seq}-{random}/
 *     workspace/          the tree, regular files only (the run's workspace root)
 *     billing-service/    the billing team's project next door, from billing-service-template/
 * </pre>
 * The neighbour is on disk so that refusing {@code ../billing-service/...} is a real refusal, and so that it can be
 * shown unchanged: it is written from the template every time, and no edit can name it. Only regular files are
 * written ({@code CREATE_NEW} never follows a link), and since every folder is new, nothing a previous call or a
 * sandboxed test wrote can survive into the next one.
 */
@Component
public class Workspaces implements WorkspaceTrees {

    private static final Logger log = LoggerFactory.getLogger(Workspaces.class);
    private static final SortedMap<String, String> NEIGHBOUR = ClasspathTree.load("billing-service-template");

    private final CodeHost codeHost;
    private final EditLog edits;
    private final CodeHostFaults faults;
    private final Path root;

    Workspaces(CodeHost codeHost, EditLog edits, CodeHostFaults faults, AgentProperties properties) {
        this.codeHost = codeHost;
        this.edits = edits;
        this.faults = faults;
        this.root = properties.workspace().root().toAbsolutePath().normalize();
    }

    @Override
    public SortedMap<String, String> tree(WorkspaceRef ref) {
        faults.beforeRead(ref.baseRevision());
        var tree = new TreeMap<String, String>();
        codeHost.revision(ref.baseRevision()).files().forEach((path, content) -> {
            if (!path.equals(PathGuard.relative(path))) {
                throw new IllegalStateException("revision " + ref.baseRevision() + " has a path outside a workspace: " + path);
            }
            tree.put(path, content);
        });
        var recorded = edits.first(ref.editsRunId(), ref.editCount());
        if (recorded.size() != ref.editCount()) {
            throw new IllegalStateException("run " + ref.editsRunId() + " has " + recorded.size() + " edits, not "
                    + ref.editCount());
        }
        recorded.forEach(edit -> edit.applyTo(tree));
        return Collections.unmodifiableSortedMap(tree);
    }

    /** A fresh folder holding the workspace {@code ref} names and the neighbour; close it to delete it. */
    public Materialised materialise(WorkspaceRef ref, String label) {
        SortedMap<String, String> tree = tree(ref);
        Path dir = root.resolve(label.replaceAll("[^A-Za-z0-9._-]", "_") + "-" + UUID.randomUUID().toString().substring(0, 8));
        try {
            Files.createDirectories(root);
            Files.createDirectory(dir); // fails if it exists: never reused
            var materialised = new Materialised(dir, dir.resolve("workspace"), tree);
            writeFiles(materialised.workspace(), tree);
            writeFiles(dir.resolve("billing-service"), NEIGHBOUR);
            return materialised;
        } catch (IOException e) {
            delete(dir);
            throw new UncheckedIOException("could not materialise " + ref + " into " + dir, e);
        }
    }

    private static void writeFiles(Path into, Map<String, String> files) throws IOException {
        Files.createDirectory(into);
        for (var file : files.entrySet()) {
            Path target = into.resolve(PathGuard.relative(file.getKey()));
            Files.createDirectories(target.getParent());
            try (OutputStream out = Files.newOutputStream(target, StandardOpenOption.CREATE_NEW,
                    StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
                out.write(file.getValue().getBytes(StandardCharsets.UTF_8));
            }
        }
    }

    private static void delete(Path dir) {
        if (!Files.exists(dir, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try (Stream<Path> all = Files.walk(dir)) { // doesn't follow links: a link is deleted, not its target
            for (Path path : all.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        } catch (IOException | UncheckedIOException e) {
            log.warn("could not delete {} (its name is never reused): {}", dir, e.toString());
        }
    }

    /**
     * One materialisation.
     *
     * @param dir       the folder holding both projects
     * @param workspace the run's workspace root: what file tools and the sandbox see
     * @param tree      what was written there
     */
    public record Materialised(Path dir, Path workspace, SortedMap<String, String> tree) implements AutoCloseable {

        @Override
        public void close() {
            delete(dir);
        }
    }
}
