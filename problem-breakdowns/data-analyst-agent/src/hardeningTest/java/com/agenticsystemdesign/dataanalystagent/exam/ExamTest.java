package com.agenticsystemdesign.dataanalystagent.exam;

import static org.assertj.core.api.Assertions.assertThat;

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
import java.sql.Connection;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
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
                        + "'Popcorn' AND (paid_at - interval '6 hours')::date IN ('2026-04-11', '2026-04-12')", "")));
        ByHand.setUp(superuser());
        try {
            assertThat(heldOut.withNumbers(superuser(), tills())).extracting(ExamQuestion::expect).hasToString(
                    "[[2021.70], [12108.20, 11663.60], [352]]");
        } finally {
            ByHand.remove(superuser());
        }
    }

    private Result sit(Candidate candidate, ExamQuestion question) {
        return exam.sit(List.of(candidate), List.of(question), result -> { }).results().getFirst();
    }
}
