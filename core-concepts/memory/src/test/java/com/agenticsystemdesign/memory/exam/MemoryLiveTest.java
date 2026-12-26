package com.agenticsystemdesign.memory.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.agenticsystemdesign.memory.answer.AnswerStep;
import com.agenticsystemdesign.memory.exam.Exam.Version;
import com.agenticsystemdesign.memory.gateway.ModelAdapter;
import com.agenticsystemdesign.memory.naive.PlainNotes;
import com.agenticsystemdesign.memory.rival.WholeRecord;
import com.agenticsystemdesign.memory.support.WithDatabase;
import com.agenticsystemdesign.memory.tidy.Desk;
import com.agenticsystemdesign.memory.tidy.TidyUp;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * The exam with a real model. How good the answers are is reported, not demanded: the test fails when there is nothing to
 * report. Every result is saved in {@code build/evals} as it comes, and a later run goes on from there.
 *
 * <pre>AGENT_MODEL_PROVIDER=ollama ./gradlew :core-concepts:memory:liveTest --tests '*heldOut*' -i | grep LIVE</pre>
 *
 * <p>With {@code MEMORY_EXAM=haiku AGENT_MODEL_PROVIDER=anthropic} and a key in {@code ANTHROPIC_API_KEY}, the record and
 * the file sit the same exam on Claude Haiku 5.5, for at most about $0.10 of real money.
 */
@Tag("live")
@SpringBootTest
class MemoryLiveTest extends WithDatabase {

    private static final boolean HAIKU = "haiku".equals(System.getenv("MEMORY_EXAM"));

    @Autowired private TidyUp tidyUp;
    @Autowired private Desk desk;
    @Autowired private AnswerStep answers;
    @Autowired private WholeRecord wholeRecord;
    @Autowired private PlainNotes plainNotes;
    @Autowired private ModelAdapter adapter;

    /** One small customer, to see that everything works. It isn't a measurement. */
    @Test
    void sample() throws Exception {
        sit("sample");
    }

    @Test
    void heldOut() throws Exception {
        sit("held-out");
    }

    private void sit(String name) throws Exception {
        assertThat(adapter.model()).as("AGENT_MODEL_PROVIDER and MEMORY_EXAM have to agree on who sits the exam")
                .contains(HAIKU ? "haiku" : "qwen");
        Optional<ExamSet> set = ExamSet.read("/" + name + ".yaml");
        assumeTrue(set.isPresent(), name + ".yaml isn't in src/test/resources");
        assertThat(set.get().mistakes()).as("keys that can't be right; no model has seen the set yet").isEmpty();
        clock.set(set.get().today() + "T10:00:00Z");
        List<Version> versions = HAIKU ? List.of(Version.WHOLE_RECORD, Version.FILE) : List.of(Version.values());
        Results results = new Results(Path.of("build/evals", name + (HAIKU ? "-haiku" : "-local") + ".jsonl"),
                HAIKU ? 0.10 : 1.00); // for the local model a shadow price, and only a stop for a run gone wild
        new Exam(new Exam.Tools(log, files, reader, tidyUp, answers, wholeRecord, plainNotes, runs,
                new PeopleAtTheDesk(desk, files, superuser())), Duration.ofSeconds(20), results)
                .sit(set.get(), versions, this::customer);
        results.mistakes().forEach(line -> System.out.println("LIVE " + line));
        System.out.println("LIVE " + name + ", " + adapter.model());
        results.tables(versions).forEach(line -> System.out.println("LIVE " + line));
    }
}
