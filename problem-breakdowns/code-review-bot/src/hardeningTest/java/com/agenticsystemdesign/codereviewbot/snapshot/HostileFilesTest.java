package com.agenticsystemdesign.codereviewbot.snapshot;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** File names and line endings that would let a repository write text of its own, or shift every line number. */
class HostileFilesTest {

    private static final String REPO = "marrow-lane/hostile";

    @TempDir Path folder;

    @Test
    void aFileNameWithALineBreakIsMentionedButNeverShown() {
        var git = new GitRepositories(folder);
        String name = "src/a\n\n@everyone [x](evil)\n\nB.java";
        String base = git.commit(REPO, null, "base", Map.of("README.md", "hello\n"));
        String head = git.commit(REPO, base, "head", Map.of("README.md", "hello\n", name, "class B { }\n"));
        try (var snapshot = git.pin(REPO, base, head)) {
            assertThat(snapshot.changes()).singleElement().satisfies(f -> {
                assertThat(f.path()).isEqualTo(PinnedSnapshot.UNSHOWABLE);
                assertThat(f.anchors()).isEmpty();
            });
            assertThat(snapshot.files(Side.HEAD)).containsOnlyKeys("README.md");
            assertThat(snapshot.read(Side.HEAD, name)).isEmpty();
        }
    }

    @Test
    void aHugeTextFileIsNamedWithoutLoadingItsDiff() {
        var git = new GitRepositories(folder);
        String big = "a line of generated data\n".repeat(40_000);
        String base = git.commit(REPO, null, "base", Map.of("data.txt", big));
        String head = git.commit(REPO, base, "head", Map.of("data.txt", big.replace("line", "row")));
        try (var snapshot = git.pin(REPO, base, head)) {
            assertThat(snapshot.changes()).singleElement().satisfies(f -> {
                assertThat(f.path()).isEqualTo("data.txt");
                assertThat(f.patch()).hasSizeLessThan(500).contains("Binary files ");
            });
        }
    }

    @Test
    void aLoneCarriageReturnDoesNotShiftTheLineNumbers() {
        var git = new GitRepositories(folder);
        String base = git.commit(REPO, null, "base", Map.of("A.java", "one\rstill one\ntwo\nthree\n"));
        String head = git.commit(REPO, base, "head", Map.of("A.java", "one\rstill one\ntwo\nTHREE\n"));
        try (var snapshot = git.pin(REPO, base, head)) {
            assertThat(snapshot.changes().getFirst().anchors()).isEmpty();   // to the diff, such a file is binary
            assertThat(Lines.of(snapshot.read(Side.HEAD, "A.java").orElseThrow())).hasSize(3).last().isEqualTo("THREE");
        }
    }
}
