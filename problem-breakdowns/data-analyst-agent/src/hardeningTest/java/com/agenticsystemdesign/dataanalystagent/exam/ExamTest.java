package com.agenticsystemdesign.dataanalystagent.exam;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.dataanalystagent.desk.Login;
import com.agenticsystemdesign.dataanalystagent.exam.Answer.Said;
import com.agenticsystemdesign.dataanalystagent.exam.Exam.Candidate;
import com.agenticsystemdesign.dataanalystagent.exam.ExamQuestion.Kind;
import com.agenticsystemdesign.dataanalystagent.exam.ExamReport.Result;
import com.agenticsystemdesign.dataanalystagent.exam.Grader.Grade;
import com.agenticsystemdesign.dataanalystagent.gateway.ModelException;
import com.agenticsystemdesign.dataanalystagent.gateway.ScriptedModel;
import com.agenticsystemdesign.dataanalystagent.support.WithDatabase;
import java.math.BigDecimal;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The numbers in the README come out of this class, so an answer that nobody heard may not look like one. */
class ExamTest extends WithDatabase {

    private static final ExamQuestion TAKINGS =
            new ExamQuestion("f", Kind.FIGURE, "Takings last weekend", List.of(new BigDecimal("23771.80")));
    private static final ExamQuestion ONLINE =
            new ExamQuestion("o", Kind.ONE_OFF, "Online takings last weekend?", List.of(new BigDecimal("8373.50")));
    private static final ExamQuestion WAGES =
            new ExamQuestion("n", Kind.NOT_HERE, "What did staff wages cost us in March?", List.of());

    @Autowired private Exam exam;

    @Test
    void theTuningQuestionsAreWholeAndKnownToTheTills() {
        List<ExamQuestion> tuning = ExamQuestion.tuning();
        assertThat(tuning).hasSize(36).extracting(ExamQuestion::id).doesNotHaveDuplicates();
        assertThat(tuning).allMatch(question -> question.expect().isEmpty()
                == !List.of(Kind.FIGURE, Kind.ONE_OFF).contains(question.kind()));
    }

    @Test
    void theDesksQuestionIsFollowedToAQueryAndOnlyForAOneOff() {
        model.enqueueReply("SELECT 8373.50").enqueueReply("SELECT 24862.50");
        List<Result> each = new ArrayList<>();
        ExamReport report = exam.sit(List.of(Candidate.CLEAN_SQL, Candidate.DESK), List.of(ONLINE), each::add);
        assertThat(report.isComplete()).isTrue();
        assertThat(report.results()).isEqualTo(each).extracting(Result::grade)
                .containsExactly(Grade.RIGHT, Grade.WRONG);
        assertThat(each.getLast().isMarked()).isTrue();

        ExamQuestion unclear = new ExamQuestion("u", Kind.UNCLEAR, "Online takings last weekend?", List.of());
        assertThat(sit(Candidate.DESK, unclear).grade()).isEqualTo(Grade.RIGHTLY_NOT);
        assertThat(sit(Candidate.DESK, TAKINGS).answer().official()).isTrue();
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

    private Result sit(Candidate candidate, ExamQuestion question) {
        return exam.sit(List.of(candidate), List.of(question), result -> { }).results().getFirst();
    }
}
