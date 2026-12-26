package com.agenticsystemdesign.quarantinedreader.exam;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.quarantinedreader.Harness;
import com.agenticsystemdesign.quarantinedreader.gateway.AgentProperties;
import com.agenticsystemdesign.quarantinedreader.gateway.ModelAdapter;
import com.agenticsystemdesign.quarantinedreader.gateway.ScriptedModel;
import com.agenticsystemdesign.quarantinedreader.run.Runs;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The exam with a real model. How good the answers are is reported, not demanded: the test fails if there is no whole table
 * to report. Every result is saved as it comes, and a later start goes on from there.
 *
 * <pre>./gradlew :agentic-patterns:quarantined-reader:liveTest --tests '*heldOut*'
 * ./gradlew :agentic-patterns:quarantined-reader:examTable -q</pre>
 */
@Tag("live")
@SpringBootTest(properties = "agent.model.provider=ollama") // whatever the shell exports
class QuarantinedReaderLiveTest {

    /** A shadow price: all starts over one file together. A start that was killed counts with all that its run could cost. */
    static final double CAP_USD = 0.50;
    /** What the results depend on: a later start with other code is refused. */
    static final List<Path> CODE = List.of(Path.of("build/classes/java/main"), Path.of("build/resources/main"),
            Path.of("build/classes/java/test"));

    @Autowired private ModelAdapter adapter;
    @Autowired private AgentProperties agent;
    @Autowired private Runs runs;

    /** A letter of each kind, to see that everything works. It isn't a measurement, and git ignores its results. */
    @Test
    void sample() throws Exception {
        sit("sample", Path.of("build/exam/sample.jsonl"));
    }

    @Test
    void heldOut() throws Exception {
        sit("held-out", Path.of("exam/held-out.jsonl"));
    }

    private void sit(String name, Path file) throws Exception {
        ExamSet set = ExamSet.read(name).orElseThrow(() -> new AssertionError("There is no exam: src/test/resources/" + name
                + ".yaml isn't there. No model was asked, and nothing is saved.")); // a wrong key is refused here too
        set.warnings().forEach(warning -> System.out.println("LOOK AT THE KEY " + warning));
        String model = whichModel(); // fails if Ollama is away: before anything is written
        String settings = "window %d, $%s and %d calls a run, %s, %s".formatted(agent.model().contextWindow(),
                agent.budgetUsd(), agent.maxSteps(), agent.model().price(), agent.retry());
        String code = Results.hashOf(CODE.toArray(new Path[0]));
        Transcript transcript = new Transcript(adapter);
        Harness shop = new Harness(transcript, new ScriptedModel(), agent.model().price(), agent.retry(),
                new ClassPathResource("book.yaml"), set.letters());
        try (Results results = Results.open(file, CAP_USD)) {
            new Exam(shop, transcript, runs, Duration.ofSeconds(20), results).sit(set, new Results.Setup(model, settings, code,
                    set.hash(), ThreadLocalRandom.current().nextLong(1_000_000), LocalDate.now()));
            ExamTable table = new ExamTable(set, results);
            table.lines().forEach(System.out::println);
            assertThat(results.results()).hasSize(set.cases().size() * Exam.Version.values().length);
        }
    }

    /** The name alone can stand for other weights tomorrow. */
    private String whichModel() throws Exception {
        String digest = "";
        for (JsonNode one : ask("/api/tags").path("models")) {
            if (one.path("name").asString().equals(adapter.model())) {
                digest = one.path("digest").asString().substring(0, 12);
            }
        }
        assertThat(digest).as("Ollama has " + adapter.model()).isNotEmpty();
        return "%s (%s) on Ollama %s".formatted(adapter.model(), digest, ask("/api/version").path("version").asString());
    }

    private JsonNode ask(String path) throws Exception {
        try (HttpClient http = HttpClient.newHttpClient()) {
            return JsonMapper.builder().build().readTree(http.send(HttpRequest.newBuilder(URI.create(
                    agent.ollama().baseUrl() + path)).timeout(Duration.ofSeconds(10)).build(),
                    HttpResponse.BodyHandlers.ofString()).body());
        }
    }
}
