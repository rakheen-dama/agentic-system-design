package com.agenticsystemdesign.codereviewbot.snapshot;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.codereviewbot.support.World;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A review reads the two commits it was asked about, whatever happens to the branch meanwhile. */
class PinnedSnapshotTest {

    private static final String REPO = "marrow-lane/allotments";
    private static final String SEASON = "src/main/java/lane/marrow/season/Season.java";

    @TempDir Path folder;

    @Test
    void aPushDuringTheReviewDoesNotChangeWhatTheReviewReads() {
        var git = new GitRepositories(folder);
        String base = git.commit(REPO, null, "Open the lane", World.base());
        String head = git.commit(REPO, base, "Season ends on its last day", World.head("season-last-day"));

        try (var snapshot = git.pin(REPO, base, head)) {
            git.commit(REPO, head, "Delete everything", Map.of("README.md", "gone"));

            assertThat(snapshot.files(Side.BASE)).isEqualTo(World.base());
            assertThat(snapshot.files(Side.HEAD)).isEqualTo(World.head("season-last-day"));
            var changed = snapshot.changes();
            assertThat(changed).singleElement().satisfies(file -> {
                assertThat(file.path()).isEqualTo(SEASON);
                assertThat(file.anchors()).containsExactly(6, 10, 14);   // the comment, of(), contains()
                assertThat(file.patch()).contains("-        return new Season(", "+        return new Season(");
            });
        }
    }

    @Test
    void aPathCanOnlyNameAFileInTheCommit() throws Exception {
        Files.writeString(folder.resolve("secret.txt"), "a file on this machine");
        var git = new GitRepositories(folder);
        String sha = git.commit(REPO, null, "Open the lane", World.base());

        try (var snapshot = git.pin(REPO, sha, sha)) {
            assertThat(snapshot.read(Side.HEAD, SEASON)).isPresent();
            for (String path : new String[] {"../secret.txt", "../../secret.txt", folder + "/secret.txt", "src", "",
                    "/", "src/main/../../../secret.txt", "a\0b"}) {
                assertThat(snapshot.read(Side.HEAD, path)).as(path).isEmpty();
            }
        }
    }
}
