package com.agenticsystemdesign.multiagentcoordination.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import com.agenticsystemdesign.multiagentcoordination.Evening;
import com.agenticsystemdesign.multiagentcoordination.gateway.AgentProperties;
import com.agenticsystemdesign.multiagentcoordination.gateway.ModelException;
import com.agenticsystemdesign.multiagentcoordination.gateway.ModelRequest;
import com.agenticsystemdesign.multiagentcoordination.gateway.ModelResponse;
import com.agenticsystemdesign.multiagentcoordination.gateway.Price;
import com.agenticsystemdesign.multiagentcoordination.gateway.Retry;
import com.agenticsystemdesign.multiagentcoordination.gateway.ScriptedModel;
import com.agenticsystemdesign.multiagentcoordination.mill.Mill;
import com.agenticsystemdesign.multiagentcoordination.plan.Version;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

/** The exam decides numbers, so it is tested like a guarantee: what it counts, what it doesn't, and how it carries on. */
class ExamTest {

    private static final Mill MILL = Mill.load();
    private static final AgentProperties AGENT = new AgentProperties(new AgentProperties.ModelSettings("scripted", "scripted",
            8192, new Price(0.10, 0.50, 0.01)), new AgentProperties.Ollama("http://tamsin:secret@x"),
            new AgentProperties.Anthropic("secret", "x", "claude"), 0.02, 30, Duration.ZERO, Duration.ZERO,
            new Retry(2, Duration.ZERO, Duration.ZERO));

    @TempDir
    private Path folder;
    private final ScriptedModel model = new ScriptedModel();
    private List<ExamLetter> letters;

    @BeforeEach
    void theFilmedLetters() throws IOException {
        try (InputStream file = ExamTest.class.getResourceAsStream("/filmed-letters.json")) {
            letters = ExamLetter.read(file, new ExamWorld(MILL)).subList(0, 2);
        }
        model.respondWith(ExamTest::answer);
    }

    private static ModelResponse answer(ModelRequest request) {
        boolean free = Evening.text(request).contains("MILL_FLOOR at 17:00");
        return ScriptedModel.reply(switch (request.purpose()) {
            case "music" -> Evening.music("M1", free ? "MILL_FLOOR 17:00" : "MILL_FLOOR 19:00");
            case "supper" -> Evening.supper("S10", free ? "MILL_FLOOR 17:00" : "MILL_FLOOR 19:00");
            case "games" -> Evening.games("G2", "YARD 17:00");
            default -> Evening.needs();
        });
    }

    private static Setup setup(String sources) {
        return new Setup("filmed", sources, "scripted", AGENT.toString(), "abc", "2027-01-01",
                JsonMapper.shared().createArrayNode());
    }

    private ResultsFile file() throws IOException {
        return ResultsFile.open(folder.resolve("exam.jsonl"), setup("one"));
    }

    private void sit(double budgetUsd) throws IOException {
        new Exam(MILL, model, AGENT, budgetUsd).sit(letters, file());
    }

    @Test
    void everyLetterGoesToEveryVersionOnceAndEveryCallIsSaved() throws IOException {
        sit(1);
        sit(1);
        List<Result> results = file().results();
        assertThat(results).hasSize(8);
        assertThat(results.stream().map(Result::version).toList()).as("who comes first takes turns").containsExactly(
                Version.SHARED_MAP, Version.ONE_READER, Version.IN_TURN, Version.TEAM,
                Version.ONE_READER, Version.IN_TURN, Version.TEAM, Version.SHARED_MAP);
        assertThat(model.received()).as("3 + 1 + 3 + 4 calls a letter, and none twice").hasSize(22);
        Result team = results.get(3);
        assertThat(team.calls()).hasSize(4).allMatch(call -> call.usd() > 0 && call.tokensRead() > 1_000);
        assertThat(team.onTheWay()).singleElement().asString().contains("MILL_FLOOR is taken");
        assertThat(team.booked()).hasSize(3);
        assertThat(Files.readString(folder.resolve("exam.jsonl"))).doesNotContain("secret");
    }

    /** One failed try is the gateway's business. If the model stays away, the plan isn't a result. */
    @Test
    void anOutageIsNotAnAnswer() throws IOException {
        AtomicInteger calls = new AtomicInteger();
        model.respondWith(request -> {
            int call = calls.incrementAndGet();
            if (call == 2 || call >= 6) {
                throw new ModelException(ModelException.Kind.RETRYABLE, "Ollama returned 500", null);
            }
            return answer(request);
        });
        assertThatIllegalStateException().isThrownBy(() -> sit(1)).withMessageContaining("a call failed, so F1 IN_TURN isn't "
                + "counted").withMessageContaining("Ollama returned 500");
        assertThat(file().results()).extracting(Result::version).containsExactly(Version.SHARED_MAP, Version.ONE_READER);

        model.respondWith(ExamTest::answer);
        sit(1);
        assertThat(file().results()).as("it carries on with that letter").hasSize(8);
    }

    @Test
    void aMistakeOfOursIsNotTheModelsAnswer() {
        model.respondWith(request -> {
            throw new IllegalStateException("our adapter");
        });
        assertThatIllegalStateException().isThrownBy(() -> sit(1)).withMessageContaining("a mistake of ours in F1 SHARED_MAP");
    }

    /** What earlier starts have spent counts as well. */
    @Test
    void theWholeExamHasABudgetOfItsOwn() throws IOException {
        assertThatIllegalStateException().isThrownBy(() -> sit(0.019)).withMessageContaining("$0.0000 are spent");
        assertThat(model.received()).isEmpty();
        sit(1);
        double spent = file().results().stream().flatMap(result -> result.calls().stream()).mapToDouble(Result.Call::usd).sum();
        letters = List.of(new ExamLetter("new", "possible", letters.getFirst().request(), letters.getFirst().party(),
                letters.getFirst().parts(), letters.getFirst().wishes(), List.of()));
        assertThatIllegalStateException().isThrownBy(() -> sit(spent + 0.0199)).withMessageContaining("are spent");
    }

    /** A stop can leave half a line. And what other code, letters or settings have made isn't mixed with this. */
    @Test
    void aFileIsCarriedOnOnlyByWhatMadeIt() throws IOException {
        sit(1);
        Path file = folder.resolve("exam.jsonl");
        String whole = Files.readString(file);
        Files.writeString(file, "{\"letter\": \"F1\", \"vers", StandardOpenOption.APPEND);
        assertThat(file().results()).hasSize(8);
        assertThat(Files.readString(file)).isEqualTo(whole);

        assertThatIllegalStateException().isThrownBy(() -> ResultsFile.open(file, setup("two")))
                .withMessageContaining("was made by other code");
        Setup one = setup("one");
        for (Setup other : List.of(
                new Setup("exam", one.sources(), one.model(), one.settings(), "abc", one.day(), one.letters()),
                new Setup(one.set(), one.sources(), "another", one.settings(), "abc", one.day(), one.letters()),
                new Setup(one.set(), one.sources(), one.model(), "another", "abc", one.day(), one.letters()))) {
            assertThatIllegalStateException().isThrownBy(() -> ResultsFile.open(file, other));
        }
        assertThat(ResultsFile.open(file, new Setup(one.set(), one.sources(), one.model(), one.settings(), "def", "2027-01-02",
                one.letters())).results()).as("another day, or a commit that changed no source").hasSize(8);
    }

    @Test
    void oneChangedLetterInAnySourceMakesAnotherIdentity() throws IOException {
        Path module = folder.resolve("repo/patterns/module");
        for (String source : List.of("src/main/A.java", "src/main/mill.yaml", "src/test/java/B.java", "build.gradle.kts",
                "../../gradle/libs.versions.toml", "letters.json")) {
            Path file = module.resolve(source).normalize();
            Files.createDirectories(file.getParent());
            Files.writeString(file, "one");
        }
        Path letters = module.resolve("letters.json");
        String before = Setup.sources(module, letters);
        assertThat(Setup.sources(module, letters)).isEqualTo(before);
        for (String source : List.of("src/main/A.java", "src/main/mill.yaml", "src/test/java/B.java", "build.gradle.kts",
                "../../gradle/libs.versions.toml", "letters.json")) {
            Path file = module.resolve(source);
            Files.writeString(file, "two");
            assertThat(Setup.sources(module, letters)).as(source).isNotEqualTo(before);
            Files.writeString(file, "one");
        }
        Files.move(module.resolve("src/main/A.java"), module.resolve("src/main/C.java"));
        assertThat(Setup.sources(module, letters)).as("another name").isNotEqualTo(before);
    }

    /** Nothing may be written for a model that isn't there. */
    @Test
    void aModelThatCannotBeReachedIsNotedBeforeAnythingIsWritten() {
        assertThatIllegalStateException().isThrownBy(() -> Setup.localModel("http://127.0.0.1:1", "qwen3.5:4b"))
                .withMessageStartingWith("no answer from Ollama, so nothing is measured").withNoCause();
    }
}
