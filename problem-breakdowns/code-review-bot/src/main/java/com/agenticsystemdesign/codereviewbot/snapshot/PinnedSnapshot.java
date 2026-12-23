package com.agenticsystemdesign.codereviewbot.snapshot;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.TreeSet;
import org.eclipse.jgit.diff.DiffEntry;
import org.eclipse.jgit.diff.DiffFormatter;
import org.eclipse.jgit.diff.Edit;
import org.eclipse.jgit.lib.FileMode;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ObjectLoader;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.treewalk.TreeWalk;

/**
 * The code one review is about: two commits of one repository, fixed when the review was requested.
 *
 * <p>Guarantee: every read is of one of those two commits. A commit id names its content, so a push can't change what
 * is read here. Files come from git's object store, never from a checkout: {@code ../} and a symbolic link are only
 * names that aren't files in the commit, so there is nothing on this machine to escape to.
 */
public final class PinnedSnapshot implements AutoCloseable {

    /** Larger files are generated or data: not worth a model's reading, or this process's memory. */
    static final int MAX_FILE_BYTES = 512 * 1024;

    /** Stands for a changed file whose name could write text of its own: it is mentioned, never shown or cited. */
    static final String UNSHOWABLE = "(a file whose name can't be shown)";

    /** One file the pull request changes. {@code path} is its head path; {@code anchors} see {@link #changes()}. */
    public record ChangedFile(String path, String change, TreeSet<Integer> anchors, String patch) { }

    private final Repository repository;
    private final Map<Side, ObjectId> trees;

    PinnedSnapshot(Repository repository, String baseSha, String headSha) {
        this.repository = repository;
        try (var walk = new RevWalk(repository)) {
            this.trees = Map.of(
                    Side.BASE, walk.parseCommit(ObjectId.fromString(baseSha)).getTree().copy(),
                    Side.HEAD, walk.parseCommit(ObjectId.fromString(headSha)).getTree().copy());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The text of a file, or empty if this revision has no such text file. */
    public Optional<String> read(Side side, String path) {
        if (path == null || path.isBlank()) {
            return Optional.empty();
        }
        try (TreeWalk walk = TreeWalk.forPath(repository, path, trees.get(side))) {
            return walk == null ? Optional.empty() : text(walk);
        } catch (IllegalArgumentException notAPath) {
            return Optional.empty();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Every text file of a revision, by path. */
    public Map<String, String> files(Side side) {
        Map<String, String> files = new TreeMap<>();
        try (var walk = new TreeWalk(repository)) {
            walk.addTree(trees.get(side));
            walk.setRecursive(true);
            while (walk.next()) {
                text(walk).ifPresent(text -> files.put(walk.getPathString(), text));
            }
            return files;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * What the pull request changes. A file's {@code anchors} are the head lines a comment may sit on: the lines it
     * added or edited and, where it only removed code, the lines on either side of the gap.
     */
    public List<ChangedFile> changes() {
        var out = new ByteArrayOutputStream();
        try (var diff = new DiffFormatter(out)) {
            diff.setRepository(repository);
            diff.setDetectRenames(true);
            diff.setBinaryFileThreshold(MAX_FILE_BYTES);   // a bigger file is named, and its text never loaded
            List<ChangedFile> files = new ArrayList<>();
            for (DiffEntry entry : diff.scan(trees.get(Side.BASE), trees.get(Side.HEAD))) {
                out.reset();
                diff.format(entry);
                boolean deleted = entry.getChangeType() == DiffEntry.ChangeType.DELETE;
                String path = deleted ? entry.getOldPath() : entry.getNewPath();
                if (!Lines.printable(path)) {
                    files.add(new ChangedFile(UNSHOWABLE, entry.getChangeType().name(), new TreeSet<>(), ""));
                    continue;
                }
                files.add(new ChangedFile(path, entry.getChangeType().name(),
                        deleted ? new TreeSet<>() : anchors(path, diff.toFileHeader(entry).toEditList()),
                        out.toString(StandardCharsets.UTF_8)));
            }
            return files;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private TreeSet<Integer> anchors(String path, List<Edit> edits) {
        int lastLine = read(Side.HEAD, path).map(text -> Lines.of(text).size()).orElse(0);
        TreeSet<Integer> lines = new TreeSet<>();
        for (Edit edit : edits) {
            if (edit.getType() == Edit.Type.DELETE) {
                lines.add(edit.getBeginB());         // the line before the gap (lines count from 1, edits from 0)
                lines.add(edit.getBeginB() + 1);     // and the one after it
            } else {
                for (int line = edit.getBeginB(); line < edit.getEndB(); line++) {
                    lines.add(line + 1);
                }
            }
        }
        lines.removeIf(line -> line < 1 || line > lastLine);
        return lines;
    }

    private Optional<String> text(TreeWalk walk) throws IOException {
        if (!Lines.printable(walk.getPathString())) {
            return Optional.empty();
        }
        FileMode mode = walk.getFileMode(0);
        if (mode != FileMode.REGULAR_FILE && mode != FileMode.EXECUTABLE_FILE) {
            return Optional.empty();                 // a directory, a symbolic link or a submodule
        }
        ObjectLoader blob = repository.open(walk.getObjectId(0));
        if (blob.getSize() > MAX_FILE_BYTES) {
            return Optional.empty();
        }
        try {
            String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(blob.getBytes())).toString();
            return text.indexOf('\0') >= 0 ? Optional.empty() : Optional.of(text);
        } catch (CharacterCodingException binary) {
            return Optional.empty();
        }
    }

    @Override
    public void close() {
        repository.close();
    }
}
