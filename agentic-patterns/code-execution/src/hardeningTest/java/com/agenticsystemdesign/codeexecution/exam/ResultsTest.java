package com.agenticsystemdesign.codeexecution.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.offset;

import com.agenticsystemdesign.codeexecution.exam.Exam.Cost;
import com.agenticsystemdesign.codeexecution.exam.Exam.Outcome;
import com.agenticsystemdesign.codeexecution.exam.Exam.Result;
import com.agenticsystemdesign.codeexecution.exam.Exam.Version;
import com.agenticsystemdesign.codeexecution.run.Run;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The exam's file: it survives a kill, one exam never goes on with another's results, and money is never forgotten. */
class ResultsTest {

    private static final Results.Setup SETUP = new Results.Setup("model", "settings", "code", "key", 7, LocalDate.EPOCH);
    private static final Result RESULT = new Result("T1", Version.QUERY, 1, Outcome.ANSWER, "Zoë: 15", "SELECT 15", List.of("a stop"),
            new Cost(1, 2.5, 1.5, 100, 10, 0.001));

    @TempDir private Path folder;
    private Path file;

    @BeforeEach
    void name() {
        file = folder.resolve("exam.jsonl");
    }

    @Test
    void aLaterStartFindsEveryResultAndTheFirstStartsSeed() throws Exception {
        try (Results results = open()) {
            results.begin(SETUP);
            results.save(RESULT);
        }
        try (Results results = open()) {
            assertThat(results.begin(new Results.Setup("model", "settings", "code", "key", 8, LocalDate.MAX))).isEqualTo(SETUP);
            assertThat(results.results()).containsExactly(RESULT);
            assertThat(results.has("T1", Version.QUERY, 1)).isTrue();
            assertThat(results.has("T1", Version.QUERY, 2)).isFalse();
        }
    }

    @Test
    void anotherModelOtherSettingsCodeOrKeysDoNotGoOnWithIt() throws Exception {
        try (Results results = open()) {
            results.begin(SETUP);
            for (Results.Setup other : List.of(new Results.Setup("other", "settings", "code", "key", 7, LocalDate.EPOCH),
                    new Results.Setup("model", "other", "code", "key", 7, LocalDate.EPOCH),
                    new Results.Setup("model", "settings", "other", "key", 7, LocalDate.EPOCH),
                    new Results.Setup("model", "settings", "code", "other", 7, LocalDate.EPOCH))) {
                assertThatThrownBy(() -> results.begin(other)).as(other.toString()).hasMessageContaining("Two exams don't mix");
            }
            assertThatThrownBy(this::open).hasMessageContaining("another exam is writing");
        }
    }

    /** Before a run its whole budget is written down, and what it cost when it ends. A kill in between costs all of it. */
    @Test
    void everyRunCountsAndAKilledOneInFull() throws Exception {
        try (Results results = open()) {
            results.begin(SETUP);
            Run cheap = run("a");
            results.starts(cheap);
            assertThat(saved().spentUsd()).as("before the first call").isEqualTo(0.02);
            cheap.settle(0, 0.001);
            results.ends(cheap);
            Run other = run("b");
            results.starts(other);
            other.settle(0, 0.002);
            results.ends(other);
            assertThat(saved().spentUsd()).isEqualTo(0.003, offset(1e-9));
            results.starts(run("killed"));
        }
        assertThat(saved().spentUsd()).isEqualTo(0.023, offset(1e-9));
        try (Results results = Results.open(file, 0.04)) {
            assertThatThrownBy(() -> results.starts(run("c"))).hasMessageContaining("the exam may cost $0.04: $0.023000 are spent");
            assertThat(results.spentUsd()).isEqualTo(0.023, offset(1e-9));
        }
    }

    @Test
    void aLineThatAKillCutOffIsDroppedAndTheNextOneIsReadable() throws Exception {
        try (Results results = open()) {
            results.begin(SETUP);
            results.save(RESULT);
        }
        byte[] whole = Files.readAllBytes(file);
        int insideTheUmlaut = new String(whole, StandardCharsets.UTF_8).indexOf('ë') + 1;
        Files.write(file, Arrays.copyOf(whole, insideTheUmlaut));
        assertThat(saved().results()).isEmpty();
        try (Results results = open()) {
            assertThat(results.results()).isEmpty();
            results.save(RESULT);
        }
        assertThat(saved().results()).containsExactly(RESULT);
    }

    @Test
    void aLineThatCannotBeReadStopsEverything() throws Exception {
        for (String broken : List.of("{\"result\": {\"id\": \"T1\"}}", "{", "{}", "{\"paid\": {\"run\": \"a\", \"usd\": -1}}")) {
            Files.deleteIfExists(file);
            try (Results results = open()) {
                results.begin(SETUP);
            }
            Files.writeString(file, broken + "\n", StandardOpenOption.APPEND);
            assertThatThrownBy(this::open).as(broken).hasMessageContaining("line 2 can't be read");
        }
        Files.writeString(file, "{\"paid\": {\"run\": \"a\", \"usd\": 1}}\n");
        assertThatThrownBy(this::open).hasMessageContaining("doesn't start with who sat the exam");
    }

    @Test
    void theHashChangesWithAnyFileAndItsName() throws Exception {
        Path code = Files.createDirectories(folder.resolve("code/deep"));
        Files.writeString(code.resolve("a"), "1");
        String before = Results.hashOf(folder.resolve("code"));
        assertThat(Results.hashOf(folder.resolve("code"))).isEqualTo(before);
        Files.writeString(code.resolve("a"), "2");
        String content = Results.hashOf(folder.resolve("code"));
        Files.move(code.resolve("a"), code.resolve("b"));
        String name = Results.hashOf(folder.resolve("code"));
        assertThat(List.of(before, content, name)).doesNotHaveDuplicates();
    }

    private Results open() throws IOException {
        return Results.open(file, 1.00);
    }

    private Results saved() throws IOException {
        return Results.read(file);
    }

    private static Run run(String id) {
        return new Run(id, 0.02, 8);
    }
}
