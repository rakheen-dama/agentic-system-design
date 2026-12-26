package com.agenticsystemdesign.memory.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.agenticsystemdesign.memory.answer.AnswerStep;
import com.agenticsystemdesign.memory.exam.Exam.Version;
import com.agenticsystemdesign.memory.gateway.AgentProperties;
import com.agenticsystemdesign.memory.gateway.ModelAdapter;
import com.agenticsystemdesign.memory.naive.PlainNotes;
import com.agenticsystemdesign.memory.rival.WholeRecord;
import com.agenticsystemdesign.memory.support.WithDatabase;
import com.agenticsystemdesign.memory.tidy.Desk;
import com.agenticsystemdesign.memory.tidy.DeskList;
import com.agenticsystemdesign.memory.tidy.TidyUp;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.Environment;
import tools.jackson.databind.json.JsonMapper;

/**
 * The exam with a real model. How good the answers are is reported, not demanded: the test fails when there is no table to
 * report. Every result is saved as it comes. A later start goes on with the first customer who isn't done, from their first
 * message, and with what is left of the same money.
 *
 * <pre>./gradlew :core-concepts:memory:liveTest --tests '*heldOut*' -i | grep LIVE</pre>
 *
 * <p>Every answer that says something waits for a reader in {@code exam/held-out-verdicts.yaml}. Let Haiku sit the exam
 * before you read: then nothing in that file tells whose answers they are. Fill it in and run the same commands again: they
 * ask no model, and print the tables.
 *
 * <p>With {@code MEMORY_EXAM=haiku} and a key in {@code ANTHROPIC_API_KEY}, the record and the file sit the same exam on
 * Claude Haiku 5.5, for at most $0.50 of real money, all starts together.
 */
@Tag("live")
@SpringBootTest(properties = "agent.model.provider=ollama") // whatever the shell exports
class MemoryLiveTest extends WithDatabase {

    /** Only the exam has it: the app runs on Ollama, or on a script. */
    @TestConfiguration(proxyBeanMethods = false)
    static class Haiku {

        @Bean
        @Primary
        @ConditionalOnProperty(name = "MEMORY_EXAM", havingValue = "haiku")
        ModelAdapter claude(Environment environment, AgentProperties agent, JsonMapper json) {
            return new AnthropicModel(environment.getRequiredProperty("ANTHROPIC_API_KEY"), "https://api.anthropic.com",
                    "claude-haiku-5-5", agent.responseTimeout(), json);
        }
    }

    @Autowired private TidyUp tidyUp;
    @Autowired private Desk desk;
    @Autowired private DeskList deskList;
    @Autowired private AnswerStep answers;
    @Autowired private WholeRecord wholeRecord;
    @Autowired private PlainNotes plainNotes;
    @Autowired private ModelAdapter adapter;
    @Autowired private AgentProperties agent;

    /** One small customer, to see that everything works. It isn't a measurement, and git ignores its results. */
    @Test
    void sample() throws Exception {
        sit("sample", Path.of("build/exam"));
    }

    @Test
    void heldOut() throws Exception {
        sit("held-out", Path.of("exam"));
    }

    private void sit(String name, Path folder) throws Exception {
        Optional<ExamSet> read = ExamSet.read("/" + name + ".yaml"); // refuses a wrong key before the first call
        assumeTrue(read.isPresent(), name + ".yaml isn't in src/test/resources");
        ExamSet set = read.get();
        boolean haiku = adapter instanceof AnthropicModel;
        List<Version> versions = haiku ? List.of(Version.WHOLE_RECORD, Version.FILE) : List.of(Version.values());
        Results results = new Results(folder.resolve(name + (haiku ? "-haiku" : "-local") + ".jsonl"),
                haiku ? 0.50 : 1.00); // real money, and a shadow price: each is one cap over all starts
        Verdicts verdicts = new Verdicts(folder.resolve(name + "-verdicts.yaml"));

        clock.set(set.today() + "T10:00:00Z");
        String settings = "window %d, $%s and %d calls a run, %s, code %s".formatted(agent.model().contextWindow(),
                agent.budgetUsd(), agent.maxSteps(), agent.model().price(), Results.hashOf(Path.of("build/classes/java/main"),
                        Path.of("build/resources/main"), Path.of("build/classes/java/test")));
        new Exam(new Exam.Tools(log, files, reader, tidyUp, answers, wholeRecord, plainNotes, runs,
                new PeopleAtTheDesk(desk, deskList, files, superuser())), Duration.ofSeconds(20), results)
                .sit(set, new Results.Setup(adapter.model(), settings, set.askedHash(), set.hash(), LocalDate.now()),
                        versions, this::customer);

        Report report = new Report(set, results, verdicts, versions);
        report.lines().forEach(line -> System.out.println("LIVE " + line));
        assertThat(report.open()).as("answers that nobody has read: fill in " + verdicts + " and run this again").isZero();
    }
}
