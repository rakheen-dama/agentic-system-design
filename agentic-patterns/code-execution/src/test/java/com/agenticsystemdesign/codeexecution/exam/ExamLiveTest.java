package com.agenticsystemdesign.codeexecution.exam;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.codeexecution.Shop;
import com.agenticsystemdesign.codeexecution.analyst.Programs;
import com.agenticsystemdesign.codeexecution.gateway.AgentProperties;
import com.agenticsystemdesign.codeexecution.gateway.GatewayConfig.Models;
import com.agenticsystemdesign.codeexecution.gateway.ModelAdapter;
import com.agenticsystemdesign.codeexecution.gateway.ModelGateway;
import com.agenticsystemdesign.codeexecution.naive.ToolLoop;
import com.agenticsystemdesign.codeexecution.rival.Queries;
import com.agenticsystemdesign.codeexecution.rival.QueryTool;
import com.agenticsystemdesign.codeexecution.run.Runs;
import com.agenticsystemdesign.codeexecution.sandbox.Docker;
import com.agenticsystemdesign.codeexecution.sandbox.DockerSandbox;
import com.agenticsystemdesign.codeexecution.tools.Door;
import com.agenticsystemdesign.codeexecution.tools.ShopTools;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The exam with a real model. How good the answers are is reported, not demanded. Every result is saved as it comes, and a
 * later start goes on from there. It writes a sheet for a reader; with the reader's grades {@link ExamTable} prints.
 *
 * <p>Whatever the shell exports, it asks the local model. {@code CODE_EXAM=anthropic} asks Claude, for real money.
 *
 * <pre>./gradlew :agentic-patterns:code-execution:liveTest --tests '*ExamLiveTest.heldOut'</pre>
 */
@Tag("live")
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = "agent.model.provider=${CODE_EXAM:ollama}")
class ExamLiveTest {

    /** All starts over one file together. A start that was killed counts with all that its run could cost. */
    private static final double CAP_USD = 0.25;

    @Autowired private Models models;
    @Autowired private AgentProperties agent;
    @Autowired private Runs runs;
    @Autowired private Docker docker;

    /** Eight questions, to see that everything works. It isn't a measurement, and git ignores its results. */
    @Test
    void tuning() throws Exception {
        sit("tuning", Path.of("build/exam"));
    }

    /** The questions of the two episodes, in four wordings each. */
    @Test
    void filmed() throws Exception {
        sit("filmed", Path.of("exam"));
    }

    @Test
    void heldOut() throws Exception {
        sit("held-out", Path.of("exam"));
    }

    private void sit(String name, Path folder) throws Exception {
        ExamSet set = ExamTable.set(name); // a wrong key is refused before anything is asked
        ModelAdapter model = models.apply(agent.model().contextWindow());
        String who = whoIs(model); // fails if Ollama is away
        String settings = "windows %d and %d, $%s and %d calls a run, %s".formatted(agent.model().contextWindow(),
                agent.model().wideWindow(), agent.budgetUsd(), agent.maxSteps(), agent.model().price());
        String code = Results.hashOf(Path.of("build/classes/java/main"), Path.of("build/resources/main"),
                Path.of("build/classes/java/test"));
        String file = name + "-" + model.model().replace(':', '-');
        try (Results results = Results.open(folder.resolve(file + ".jsonl"), CAP_USD)) {
            Exam exam = new Exam(gateway(agent.model().contextWindow()),
                    new ToolLoop(gateway(agent.model().wideWindow()), Shop.TOOLS, Door::new),
                    new Queries(new QueryTool(Shop.VAN, Shop.BOOK)), new Programs(sandbox(), Shop.TOOLS, Door::new), runs,
                    results, Duration.ofSeconds(20));
            exam.sit(set, new Results.Setup(who, settings, code, set.hash(), ThreadLocalRandom.current().nextLong(1_000_000),
                    LocalDate.now()));
            exam.repeat(new Queries(new QueryTool(ExamTable.SECOND_VAN, ExamTable.SECOND_BOOK)), new Programs(sandbox(),
                    ShopTools.over(ExamTable.SECOND_VAN, ExamTable.SECOND_BOOK), Door::new));
            new ReadersSheet(set, results).write(folder.resolve(file + "-to-grade.json"));
            if (name.equals("filmed")) {
                Files.write(folder.resolve("steps-" + model.model().replace(':', '-') + ".txt"),
                        ExamTable.stepByStep(set, results));
            }
            assertThat(results.results().stream().filter(one -> one.month() == 1)).hasSize(set.size());
        }
    }

    private ModelGateway gateway(int window) {
        return new ModelGateway(models.apply(window), agent.model().price(), window, agent.retry());
    }

    private DockerSandbox sandbox() {
        return new DockerSandbox(docker, Duration.ofSeconds(10));
    }

    /** The name alone can stand for other weights tomorrow. */
    private String whoIs(ModelAdapter model) throws Exception {
        if (model.dollars().equals("billed")) {
            return model.model();
        }
        for (JsonNode one : ask("/api/tags").path("models")) {
            if (one.path("name").asString().equals(model.model())) {
                return "%s (%s) on Ollama %s".formatted(model.model(), one.path("digest").asString().substring(0, 12),
                        ask("/api/version").path("version").asString());
            }
        }
        throw new IOException("Ollama doesn't have " + model.model());
    }

    private JsonNode ask(String path) throws Exception {
        try (HttpClient http = HttpClient.newHttpClient()) {
            return JsonMapper.builder().build().readTree(http.send(HttpRequest.newBuilder(URI.create(
                    agent.ollama().baseUrl() + path)).timeout(Duration.ofSeconds(10)).build(),
                    HttpResponse.BodyHandlers.ofString()).body());
        }
    }
}
