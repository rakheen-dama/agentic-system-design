package com.agenticsystemdesign.multiagentcoordination.exam;

import com.agenticsystemdesign.multiagentcoordination.gateway.AgentProperties;
import com.agenticsystemdesign.multiagentcoordination.gateway.ModelAdapter;
import com.agenticsystemdesign.multiagentcoordination.mill.Mill;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import tools.jackson.databind.json.JsonMapper;

/**
 * Gives the letters to every version and saves each result in build/exam. What comes out is reported, not demanded: it fails
 * only if the model can't be asked. A second start carries on where the first one stopped.
 *
 * <pre>EXAM=filmed ./gradlew :agentic-patterns:multi-agent-coordination:liveTest</pre>
 *
 * EXAM=filmed: the filmed letter in four wordings. Without it: the letters of somebody who hasn't seen the prompts, which are
 * sat once. With {@code AGENT_MODEL_PROVIDER=anthropic} and a key: Claude, for real money, and at most $0.25 in all.
 */
@Tag("live")
@SpringBootTest(webEnvironment = WebEnvironment.NONE, properties = "logging.level.llm.calls=warn")
class ExamLiveTest {

    private static final double BUDGET_USD = 0.25;

    @Autowired private ModelAdapter model;
    @Autowired private AgentProperties agent;
    @Autowired private Mill mill;

    @Test
    void theExam() throws Exception {
        String set = System.getenv().getOrDefault("EXAM", "exam");
        Path letters = Path.of("src/test/resources", set + "-letters.json");
        Assumptions.assumeTrue(Files.exists(letters), () -> letters + " isn't written yet");
        List<ExamLetter> read;
        try (var file = Files.newInputStream(letters)) {
            read = ExamLetter.read(file, new ExamWorld(mill));
        }
        String provider = agent.model().provider();
        String which = switch (provider) { // the model is looked up before anything is written
            case "ollama" -> Setup.localModel(agent.ollama().baseUrl(), model.model());
            case "anthropic" -> model.model();
            default -> throw new IllegalStateException("the exam is for a real model, not " + provider);
        };
        Setup setup = new Setup(set, Setup.sources(Path.of("").toAbsolutePath(), letters), which, agent.toString(),
                Setup.currentCommit(), LocalDate.now().toString(), JsonMapper.shared().readTree(Files.readString(letters)));
        ResultsFile file = ResultsFile.open(Path.of("build/exam", "%s-%s-%s.jsonl".formatted(set,
                model.model().replace(':', '-'), setup.sources())), setup);
        new Exam(mill, model, agent, BUDGET_USD).sit(read, file);
        ExamTable.print(file).forEach(System.out::println);
    }
}
