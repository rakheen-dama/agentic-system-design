package com.agenticsystemdesign.dataanalystagent.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import com.agenticsystemdesign.dataanalystagent.desk.Login;
import com.agenticsystemdesign.dataanalystagent.exam.Answer.Said;
import com.agenticsystemdesign.dataanalystagent.exam.Exam.Candidate;
import com.agenticsystemdesign.dataanalystagent.exam.ExamQuestion.Key;
import com.agenticsystemdesign.dataanalystagent.exam.ExamQuestion.Kind;
import com.agenticsystemdesign.dataanalystagent.exam.ExamReport.Result;
import com.agenticsystemdesign.dataanalystagent.exam.Grader.Grade;
import com.agenticsystemdesign.dataanalystagent.gateway.ModelException;
import com.agenticsystemdesign.dataanalystagent.gateway.ScriptedModel;
import com.agenticsystemdesign.dataanalystagent.read.Split;
import com.agenticsystemdesign.dataanalystagent.support.ByHand;
import com.agenticsystemdesign.dataanalystagent.support.WithDatabase;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.sql.Connection;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;

/** The numbers in the README come out of this class, so an answer that nobody heard may not look like one. */
class ExamTest extends WithDatabase {

    private static final ExamQuestion TAKINGS =
            new ExamQuestion("f", Kind.FIGURE, "Takings last weekend", List.of(new BigDecimal("23771.80")), new Key("takings",
            null, null, Split.NONE, LocalDate.of(2026, 4, 11), LocalDate.of(2026, 4, 12)));
    private static final ExamQuestion ONLINE =
            new ExamQuestion("o", Kind.ONE_OFF, "Online takings last weekend?", List.of(new BigDecimal("8373.50")),
                    null);
    private static final ExamQuestion WAGES =
            new ExamQuestion("n", Kind.NOT_HERE, "What did staff wages cost us in March?", List.of(), null);

    @Autowired private Exam exam;

    @Test
    void theTuningQuestionsAreWholeAndKnownToTheTills() {
        List<ExamQuestion> tuning = ExamQuestion.tuning();
        assertThat(tuning).hasSize(36).extracting(ExamQuestion::id).doesNotHaveDuplicates();
        assertThat(tuning).allMatch(question -> question.expect().isEmpty()
                == !List.of(Kind.FIGURE, Kind.ONE_OFF).contains(question.kind()));
        assertThat(tuning).allMatch(question -> (question.key() == null)
                == !List.of(Kind.FIGURE, Kind.NOTHING).contains(question.kind()));
    }

    /** Whoever reads the offers finds the right one wherever it stands, or takes none of them. */
    @Test
    void theCarefulPersonPicksWhatTheyMeant() {
        model.enqueueReply("SELECT 8373.50").enqueueReply("{\"figures\": [\"takings\"]}").enqueueReply("SELECT 24862.50");
        List<Result> each = new ArrayList<>();
        ExamReport report = exam.sit(List.of(Candidate.CLEAN_SQL, Candidate.DESK), List.of(ONLINE), each::add);
        assertThat(report.isComplete()).isTrue();
        assertThat(report.results()).isEqualTo(each).extracting(Result::grade)
                .containsExactly(Grade.RIGHT, Grade.WRONG_MARKED);
        assertThat(each.getLast().unread()).as("takings, online or not").isEqualTo(Grade.WRONG);

        ExamQuestion second = new ExamQuestion("s", Kind.FIGURE, "How much money came in last weekend?", TAKINGS.expect(),
                TAKINGS.key());
        model.enqueueReply("{\"figures\": [\"box_office\", \"takings\"]}");
        Result picked = sit(Candidate.DESK, second);
        assertThat(picked.grade()).isEqualTo(Grade.RIGHT);
        assertThat(picked.unread()).isEqualTo(Grade.WRONG);
        model.enqueueReply("{\"figures\": [\"box_office\"]}");
        assertThat(sit(Candidate.DESK, second).grade()).as("none of them is right").isEqualTo(Grade.NEEDLESSLY_NOT);

        ExamQuestion unclear = new ExamQuestion("u", Kind.UNCLEAR, "Our revenue last weekend?", List.of(), null);
        model.enqueueReply("{\"figures\": [\"takings\"]}");
        Result asked = sit(Candidate.DESK, unclear);
        assertThat(asked.grade()).isEqualTo(Grade.RIGHTLY_NOT);
        assertThat(asked.unread()).isEqualTo(Grade.WRONG);

        ExamQuestion two = new ExamQuestion("t", Kind.UNCLEAR, "Our revenue at Tidewell and Millfold last week?", List.of(),
                null);
        model.enqueueReply("{\"figures\": [\"takings\"]}").enqueueReply("SELECT 7");
        Result onlyQuery = sit(Candidate.DESK, two);
        assertThat(onlyQuery.grade()).isEqualTo(Grade.RIGHTLY_NOT);
        assertThat(onlyQuery.unread()).as("the query stood first, and gave a number").isEqualTo(Grade.WRONG_MARKED);

        Result atOnce = sit(Candidate.DESK, TAKINGS);
        assertThat(atOnce.grade()).isEqualTo(Grade.RIGHT);
        assertThat(atOnce.answer().marked()).isFalse();
        model.enqueueReply("SELECT NULL::numeric, 'NaN'::float8");
        assertThat(sit(Candidate.CLEAN_SQL, TAKINGS).grade()).as("no number in it").isEqualTo(Grade.NO_NUMBER);
    }

    /** An outage graded as "declined" would be right for a question about wages. */
    @Test
    void whateverKeepsAnAnswerFromBeingHeardEndsTheExamAndCountsAsNothing() throws Exception {
        for (Candidate candidate : Candidate.values()) {
            model.respondWith(request -> {
                throw new ModelException(ModelException.Kind.RETRYABLE, "no answer from Ollama", null);
            });
            ExamReport outage = exam.sit(List.of(candidate), List.of(WAGES, TAKINGS), result -> { });
            assertThat(outage.results()).singleElement().matches(result -> result.grade() == Grade.NOT_HEARD);
            assertThat(outage.isComplete()).isFalse();
            assertThat(outage.text()).isEqualTo("INCOMPLETE, so nothing is counted: no answer from Ollama\n");
        }

        // The run is over its limit, and the desk itself says so politely.
        model.reset();
        model.enqueueReply("{\"figures\": [\"takings\"]}");
        model.respondWith(request -> ScriptedModel.reply("x ".repeat(100_000)));
        Result limit = sit(Candidate.DESK, ONLINE);
        assertThat(limit.answer().said()).isEqualTo(Said.NOT_HEARD);
        assertThat(limit.answer().why()).startsWith("Stopped: ");

        model.reset();
        List<Connection> places = new ArrayList<>();
        try {
            for (int i = 0; i < 3; i++) {
                places.add(logins.open(Login.ALL));
            }
            assertThat(sit(Candidate.DESK, TAKINGS).answer().said()).as("busy").isEqualTo(Said.NOT_HEARD);
            assertThat(sit(Candidate.CLEAN_SQL, TAKINGS).answer().said()).as("busy").isEqualTo(Said.NOT_HEARD);
        } finally {
            for (Connection place : places) {
                place.close();
            }
        }
    }

    /** The two sets themselves, once they exist. A key that can't be right must show before a question is spent. */
    @Test
    void theUnseenSetsHaveKeysThatTheTillsKnow() throws Exception {
        ByHand.setUp(superuser());
        try {
            for (HeldOut set : Stream.concat(HeldOut.blind().stream(), HeldOut.fool().stream()).toList()) {
                assertThat(set.withNumbers(superuser(), tills())).hasSameSizeAs(set.questions());
            }
        } finally {
            ByHand.remove(superuser());
        }
    }

    /** An outage of three calls, in the middle of the third question. What was heard before it isn't lost or asked again. */
    @Test
    void aSetThatCanBeAskedOnceSurvivesAnOutage(@TempDir Path folder) throws Exception {
        List<ExamQuestion> set = List.of(TAKINGS, ONLINE, WAGES);
        AtomicInteger calls = new AtomicInteger();
        AtomicInteger down = new AtomicInteger(3);
        model.respondWith(request -> {
            calls.incrementAndGet();
            if (request.messages().getLast().content().contains("staff wages") && down.getAndDecrement() > 0) {
                throw new ModelException(ModelException.Kind.REJECTED, "down", null);
            }
            return ScriptedModel.reply(request.responseSchema() != null ? "{\"figures\": [\"takings\"]}" : "SELECT 5");
        });
        Path file = folder.resolve("evals/made-up.jsonl");
        Sitting sitting = sitting(file, 1);
        ExamReport report = sitting.sit(List.of(Candidate.DESK), set);
        assertThat(report.isComplete()).as("asked again until it was heard").isTrue();
        assertThat(sitting.lines()).hasSize(6).filteredOn(line -> !line.result().isHeard()).hasSize(3);

        int before = calls.get();
        ExamReport again = sitting(file, 1).sit(List.of(Candidate.DESK), set);
        assertThat(calls).as("a rerun asks for nothing").hasValue(before);
        assertThat(again.results()).as("each answer, its offers and the careless click").isEqualTo(report.results());
        assertThat(again.text()).isEqualTo(report.text());
        assertThatIllegalStateException().as("another set in this file").isThrownBy(() -> sitting(file, 1)
                .sit(List.of(Candidate.DESK), List.of(new ExamQuestion("f", Kind.FIGURE, "Other?", List.of(), null))));
    }

    @Test
    void anOutageThatStaysEndsTheRunAndTheNextOneGoesOn(@TempDir Path folder) throws Exception {
        Path file = folder.resolve("made-up.jsonl");
        model.enqueueReply("{\"figures\": [\"takings\"]}").enqueueReply("SELECT 5");
        model.respondWith(request -> {
            throw new ModelException(ModelException.Kind.REJECTED, "down", null);
        });
        ExamReport stopped = sitting(file, 1).sit(List.of(Candidate.DESK), List.of(ONLINE, WAGES, TAKINGS));
        assertThat(stopped.isComplete()).isFalse();
        assertThat(stopped.results()).hasSize(2);
        assertThat(model.received()).as("four tries for the second").hasSize(2 + 4);

        model.reset();
        model.enqueueReply("{\"figures\": []}").enqueueReply("NO: wages");
        ExamReport rest = sitting(file, 1).sit(List.of(Candidate.DESK), List.of(ONLINE, WAGES, TAKINGS));
        assertThat(rest.isComplete()).isTrue();
        assertThat(model.received()).as("the first isn't asked again").hasSize(2);
        assertThatIllegalStateException().as("no money left").isThrownBy(() -> sitting(file, 0)
                .sit(List.of(Candidate.CLEAN_SQL), List.of(WAGES)));
    }

    private Sitting sitting(Path file, double capUsd) {
        return new Sitting(exam, file, Duration.ZERO, capUsd, List::of);
    }

    /** The outage comes when somebody who doesn't read clicks the query. Then their row can't be counted either. */
    @Test
    void anOutageDuringTheCarelessClickIsNotHeardEither() {
        ExamQuestion two = new ExamQuestion("t", Kind.UNCLEAR, "Our revenue at Tidewell and Millfold last week?", List.of(),
                null);
        model.enqueueReply("{\"figures\": [\"takings\"]}")
                .respondWith(request -> ScriptedModel.reply("x ".repeat(100_000))); // over the run's limit
        ExamReport report = exam.sit(List.of(Candidate.DESK), List.of(two, TAKINGS), result -> { });
        assertThat(report.results()).as("it ends there").singleElement().satisfies(result -> {
            assertThat(result.grade()).isEqualTo(Grade.RIGHTLY_NOT);
            assertThat(result.unread()).isEqualTo(Grade.NOT_HEARD);
        });
        ExamReport alone = new ExamReport(List.of(Candidate.DESK), 1, report.results());
        assertThat(alone.isComplete()).isFalse();
        assertThat(alone.text()).startsWith("INCOMPLETE, so nothing is counted: Stopped: ");
    }

    /** The held-out questions come with keys, not numbers. */
    @Test
    void theNumbersOfAKeyAreAddedUpFromTheTillsTables() {
        LocalDate saturday = LocalDate.of(2026, 4, 11);
        LocalDate sunday = LocalDate.of(2026, 4, 12);
        HeldOut heldOut = new HeldOut(List.of(
                new HeldOut.Item("a", Kind.FIGURE, "?", "takings", "Ferry Road", null, Split.NONE, saturday, saturday,
                        null, ""),
                new HeldOut.Item("b", Kind.FIGURE, "??", "takings", null, null, Split.REGION, saturday, sunday, null, ""),
                new HeldOut.Item("c", Kind.ONE_OFF, "???", null, null, null, null, null, null,
                        "SELECT 'popcorn', sum(quantity) FROM snacks JOIN orders o ON o.id = order_id WHERE product = "
                        + "'Popcorn' AND (paid_at - interval '6 hours')::date IN ('2026-04-11', '2026-04-12')", ""),
                new HeldOut.Item("d", Kind.NOTHING, "????", "takings", "Lantern Quay", null, Split.NONE,
                        LocalDate.of(2026, 3, 15), LocalDate.of(2026, 3, 15), null, "")), 4);
        ByHand.setUp(superuser());
        try {
            assertThat(heldOut.withNumbers(superuser(), tills())).extracting(ExamQuestion::expect).hasToString(
                    "[[2021.70], [12108.20, 11663.60], [352], []]");
            assertThatIllegalStateException().isThrownBy(() -> new HeldOut(List.of(
                    new HeldOut.Item("z", Kind.NOTHING, "?", "takings", "Ferry Road", null, Split.NONE, saturday, saturday,
                            null, ""),
                    new HeldOut.Item("y", Kind.ONE_OFF, "?", null, null, null, null, null, null, "SELECT nowhere", "")), 2)
                    .withNumbers(superuser(), tills())).withMessageContaining("z: NOTHING, and the tills say [2021.70]")
                    .withMessageContaining("y: ");
        } finally {
            ByHand.remove(superuser());
        }
    }

    private Result sit(Candidate candidate, ExamQuestion question) {
        return exam.sit(List.of(candidate), List.of(question), result -> { }).results().getFirst();
    }
}
