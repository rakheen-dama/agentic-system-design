package com.agenticsystemdesign.deepresearchagent.exam;

import com.agenticsystemdesign.deepresearchagent.exam.Result.Who;
import com.agenticsystemdesign.deepresearchagent.gateway.AgentProperties;
import com.agenticsystemdesign.deepresearchagent.gateway.GatewayConfig;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelAdapter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.restclient.autoconfigure.RestClientAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;

/**
 * Asks every version, and saves each result in build/exam. What comes out is reported, not demanded: it fails only if the model
 * can't be asked, or the money is used up. A second start carries on where the first one stopped. It needs no database.
 *
 * <pre>EXAM=filmed ./gradlew :problem-breakdowns:deep-research-agent:liveTest --tests '*ExamLiveTest'</pre>
 *
 * EXAM=filmed: the questions of the videos, in four wordings each. EXAM=trial: one question, to see whether a model can be asked.
 * EXAM=exam: the questions of two people who haven't seen the prompts, which are asked once. Without it nothing is asked. With
 * {@code AGENT_MODEL_PROVIDER=anthropic} and a key, also if the shell exports both already: Claude, for real money, and at most
 * $0.40 in all: every start, every set and every version of this code write into one ledger, exam/ledger/billed.jsonl. With
 * {@code AGENT_CLAUDE_MODEL=claude-sonnet-5-6} as well: three versions, no decisions, a ledger of its own and at most $3.00
 * ({@link Sitting}). There {@code EXAM_ASKED=MODULE,ONE_PROMPT} asks these two only, and {@code EXAM_FIRST=1} the first question only:
 * the next start, with more of both, carries on in the same results and the same ledger. The local model has a ledger for its shadow prices. Each checkout has its own, and git clean -x takes it: one checkout for one exam.
 */
@Tag("live")
@SpringBootTest(classes = GatewayConfig.class, webEnvironment = WebEnvironment.NONE, properties = {
        "logging.level.llm.calls=warn",
        // nobody is waiting, and a 429 may last longer than a few seconds: about half a minute in all
        "agent.response-timeout=5m", // a model that thinks may write 7,500 tokens; what we give up on is billed all the same
        "agent.retry.max-attempts=4", "agent.retry.base-delay=5s", "agent.retry.max-delay=25s"})
@ImportAutoConfiguration({JacksonAutoConfiguration.class, RestClientAutoConfiguration.class})
class ExamLiveTest {

    @Autowired private GatewayConfig.Models models;
    @Autowired private AgentProperties agent;

    @Test
    void theExam() throws Exception {
        Path module = Path.of("").toAbsolutePath();
        String name = System.getenv("EXAM");
        Assumptions.assumeTrue(name != null, "nobody sits it by accident: EXAM=exam, filmed or trial");
        Assumptions.assumeTrue(ExamSet.files(name, module).stream().allMatch(Files::exists), "the exam's webs aren't written yet");
        ExamSet.warnings(module).forEach(one -> System.out.println("WARNING: " + one));
        ExamSet set = ExamSet.of(name, module);
        ModelAdapter model = models.apply(agent.model().wideWindow());
        String which = Setup.modelOf(agent);
        Sitting sitting = Sitting.of(which);
        List<Who> asked = sitting.only(System.getenv("EXAM_ASKED"));
        String first = System.getenv("EXAM_FIRST");
        List<ExamQuestion> questions = set.questions().stream().limit(first == null ? Long.MAX_VALUE : Long.parseLong(first)).toList();
        AgentProperties settings = sitting.settings(agent);
        Setup setup = new Setup(name, Setup.sources(module, set.files()), set.hash(), which, settings.toString(),
                Setup.currentCommit(), LocalDate.now().toString());
        try (Ledger ledger = Ledger.open(sitting.ledger(model.dollars()), sitting.capUsd())) {
            System.out.println(ledger);
            Path folder = sitting.results(name);
            ResultsFile file = ResultsFile.open(folder.resolve("%s-%s-%s.jsonl".formatted(name,
                    model.model().replace(':', '-'), setup.sources())), setup);
            try {
                new Exam(models, settings, ledger, asked).sit(questions, set.decisions(), file);
            } finally {
                System.out.println(ledger);
            }
            ExamTable.print(set, file.only(asked), folder).forEach(System.out::println);
        }
    }
}
