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
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;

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

    /**
     * For each file of results, that is for one set and one model, over all starts together. Three sets can cost three times as
     * much. A start that was killed counts with all that its run could cost.
     */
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

    /** The question of the first episode, in four wordings. */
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
        String who = model.dollars().equals("billed") ? model.model()
                : LocalModel.describe(agent.ollama().baseUrl(), model.model()); // fails if Ollama is away
        String settings = "windows %d and %d, $%s and %d calls a run, %s".formatted(agent.model().contextWindow(),
                agent.model().wideWindow(), agent.budgetUsd(), agent.maxSteps(), agent.model().price());
        String code = Results.hashOf(Path.of("build/classes/java/main"), Path.of("build/resources/main"),
                Path.of("build/classes/java/test"), Path.of("build/resources/test/second-month"));
        String file = name + "-" + model.model().replace(':', '-');
        try (Results results = Results.open(folder.resolve(file + ".jsonl"), CAP_USD)) {
            Exam exam = new Exam(gateway(agent.model().contextWindow()),
                    new ToolLoop(gateway(agent.model().wideWindow()), Shop.TOOLS, Door::new),
                    new Queries(new QueryTool(Shop.VAN, Shop.BOOK)), new Programs(sandbox(), Shop.TOOLS, Door::new), runs,
                    results, Duration.ofSeconds(20));
            List<String> missing = exam.sit(set, new Results.Setup(who, settings, code, set.hash(), ThreadLocalRandom.current().nextLong(1_000_000),
                    LocalDate.now()));
            exam.repeat(new Queries(new QueryTool(ExamTable.SECOND_VAN, ExamTable.SECOND_BOOK)), new Programs(sandbox(),
                    ShopTools.over(ExamTable.SECOND_VAN, ExamTable.SECOND_BOOK), Door::new));
            ReadersSheet.of(set, results.results()).write(folder.resolve(file + "-to-grade.json"));
            assertThat(missing).as("asked, and without a result").isEmpty();
            assertThat(ExamTable.missing(set, results.results())).isEmpty();
        }
    }

    private ModelGateway gateway(int window) {
        return new ModelGateway(models.apply(window), agent.model().price(), window, agent.retry());
    }

    private DockerSandbox sandbox() {
        return new DockerSandbox(docker, Duration.ofSeconds(10));
    }
}
