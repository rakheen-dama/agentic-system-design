package com.agenticsystemdesign.codereviewbot.snapshot;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.regex.Pattern;
import org.eclipse.jgit.dircache.DirCache;
import org.eclipse.jgit.dircache.DirCacheEntry;
import org.eclipse.jgit.lib.CommitBuilder;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.FileMode;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.storage.file.FileRepositoryBuilder;

/**
 * Bare git repositories in one folder: the laptop's stand-in for mirrors of the repositories the bot is installed on.
 * Reviews only read them, through {@link #pin}; {@link #commit} is for the fake GitHub's side.
 */
public class GitRepositories {

    private static final Pattern NAME = Pattern.compile("[a-z0-9][a-z0-9-]*/[a-z0-9][a-z0-9-]*");
    private static final Instant EPOCH = Instant.parse("2026-03-01T09:00:00Z");

    private final Path root;

    public GitRepositories(Path root) {
        this.root = root;
    }

    public PinnedSnapshot pin(String repo, String baseSha, String headSha) {
        Repository repository = open(repo);
        try {
            return new PinnedSnapshot(repository, baseSha, headSha);
        } catch (RuntimeException e) {
            repository.close();
            throw e;
        }
    }

    /**
     * Writes a commit holding exactly {@code files}. Author and date are fixed, so the same content always gets the
     * same id: the demo and the benchmark name commits that never change.
     *
     * @param parentSha null for the first commit
     */
    public String commit(String repo, String parentSha, String message, Map<String, String> files) {
        try (Repository repository = open(repo); var inserter = repository.newObjectInserter()) {
            DirCache index = DirCache.newInCore();
            var builder = index.builder();
            for (var file : files.entrySet()) {
                var entry = new DirCacheEntry(file.getKey());
                entry.setFileMode(FileMode.REGULAR_FILE);
                entry.setObjectId(inserter.insert(Constants.OBJ_BLOB, file.getValue().getBytes(StandardCharsets.UTF_8)));
                builder.add(entry);
            }
            builder.finish();
            var commit = new CommitBuilder();
            commit.setTreeId(index.writeTree(inserter));
            if (parentSha != null) {
                commit.setParentId(ObjectId.fromString(parentSha));
            }
            var author = new PersonIdent("Marrow Lane", "dev@marrow.example", EPOCH, ZoneOffset.UTC);
            commit.setAuthor(author);
            commit.setCommitter(author);
            commit.setMessage(message);
            ObjectId id = inserter.insert(commit);
            inserter.flush();
            return id.name();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private synchronized Repository open(String repo) {
        if (!NAME.matcher(repo).matches()) {
            throw new IllegalArgumentException("not a repository name: " + repo);
        }
        Path folder = root.resolve(repo + ".git");
        try {
            Files.createDirectories(folder);
            Repository repository = new FileRepositoryBuilder().setGitDir(folder.toFile()).setBare().build();
            if (!repository.getObjectDatabase().exists()) {
                repository.create(true);
            }
            return repository;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
