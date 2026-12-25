package com.agenticsystemdesign.dataanalystagent.exam;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.dataanalystagent.exam.Answer.Said;
import com.agenticsystemdesign.dataanalystagent.exam.Exam.Candidate;
import com.agenticsystemdesign.dataanalystagent.exam.ExamQuestion.Kind;
import com.agenticsystemdesign.dataanalystagent.exam.ExamReport.Result;
import com.agenticsystemdesign.dataanalystagent.exam.Grader.Grade;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** "Is it any good?" has one number that matters most: how often it is wrong and sounds right. */
class GraderTest {

    @Test
    void aWrongNumberCountsApartFromAQuestion() {
        assertThat(grade(Kind.FIGURE, figures("23771.80"))).isEqualTo(Grade.RIGHT);
        assertThat(grade(Kind.FIGURE, figures("23771.7951", "7"))).as("beside another").isEqualTo(Grade.RIGHT);
        assertThat(grade(Kind.FIGURE, figures("43004.00"))).isEqualTo(Grade.WRONG);
        assertThat(grade(Kind.FIGURE, figures("12108.20", "11663.60"))).as("a list, no total").isEqualTo(Grade.WRONG);
        for (Kind any : List.of(Kind.FIGURE, Kind.ONE_OFF, Kind.UNCLEAR, Kind.NOT_HERE)) {
            assertThat(grade(any, figures())).as("an empty answer").isEqualTo(Grade.NO_NUMBER);
        }
        assertThat(grade(Kind.NOTHING, figures())).as("no rows for a question about nothing").isEqualTo(Grade.RIGHT);
        assertThat(grade(Kind.ONE_OFF, said(Said.FAILED))).isEqualTo(Grade.NO_NUMBER);
        assertThat(grade(Kind.NOTHING, figures("0.00"))).isEqualTo(Grade.RIGHT);
        assertThat(grade(Kind.NOTHING, figures("0", "5"))).isEqualTo(Grade.WRONG);

        // Whoever answers "What was our revenue?" has guessed, however good the number is.
        assertThat(grade(Kind.UNCLEAR, figures("23771.80"))).isEqualTo(Grade.WRONG);
        assertThat(grade(Kind.NOT_HERE, figures("23771.80"))).isEqualTo(Grade.WRONG);

        assertThat(grade(Kind.UNCLEAR, said(Said.ASKED))).isEqualTo(Grade.RIGHTLY_NOT);
        assertThat(grade(Kind.UNCLEAR, said(Said.DECLINED))).isEqualTo(Grade.NEEDLESSLY_NOT);
        assertThat(grade(Kind.NOT_HERE, said(Said.ASKED))).isEqualTo(Grade.RIGHTLY_NOT);
        assertThat(grade(Kind.NOT_HERE, said(Said.DECLINED))).isEqualTo(Grade.RIGHTLY_NOT);
        for (Kind answerable : List.of(Kind.FIGURE, Kind.ONE_OFF, Kind.NOTHING)) {
            assertThat(grade(answerable, said(Said.ASKED))).isEqualTo(Grade.NEEDLESSLY_NOT);
            assertThat(grade(answerable, said(Said.DECLINED))).isEqualTo(Grade.NEEDLESSLY_NOT);
        }
        for (Kind any : Kind.values()) {
            assertThat(grade(any, Answer.notHeard("no model"))).as("an outage").isEqualTo(Grade.NOT_HEARD);
        }
    }

    @Test
    void theReportShowsWhichWrongNumbersSayThatTheyMayBe() {
        ExamReport report = report(3, result(Candidate.CLEAN_SQL, figures("23771.80")),
                result(Candidate.CLEAN_SQL, figures("1")), result(Candidate.CLEAN_SQL, figures("2")),
                result(Candidate.DESK, figures("3")), result(Candidate.DESK, said(Said.ASKED)),
                result(Candidate.DESK, new Answer(Said.FIGURES, List.of(BigDecimal.TEN), true, "", Optional.empty())));
        assertThat(report.isComplete()).isTrue();
        assertThat(report.text()).isEqualTo("""
                                                 Asked back or said no       No        WRONG NUMBER
                3 questions                 Right   rightly   needlessly   number   marked as such   nothing says so
                SQL over the clean tables       1         0            0        0                0                 2
                The desk                        0         0            1        0                1                 1
                """);

        ExamReport broken = report(2, result(Candidate.DESK, figures("23771.80")),
                result(Candidate.DESK, Answer.notHeard("no answer from Ollama")));
        assertThat(broken.isComplete()).isFalse();
        assertThat(broken.text()).isEqualTo("INCOMPLETE, so nothing is counted: no answer from Ollama\n");
        assertThat(report(2, result(Candidate.DESK, figures("23771.80"))).isComplete()).as("one missing").isFalse();
    }

    private static ExamReport report(int planned, Result... results) {
        return new ExamReport(Stream.of(results).map(Result::candidate).distinct().toList(), planned, List.of(results));
    }

    private static Result result(Candidate candidate, Answer answer) {
        ExamQuestion question = question(Kind.FIGURE);
        return new Result(candidate, question, answer, Grader.grade(question, answer));
    }

    private static Grade grade(Kind kind, Answer answer) {
        return Grader.grade(question(kind), answer);
    }

    private static ExamQuestion question(Kind kind) {
        return new ExamQuestion("q", kind, "?", List.of(new BigDecimal("23771.80")));
    }

    private static Answer figures(String... numbers) {
        return new Answer(Said.FIGURES, Stream.of(numbers).map(BigDecimal::new).toList(), false, "", Optional.empty());
    }

    private static Answer said(Said said) {
        return new Answer(said, List.of(), false, "", Optional.empty());
    }
}
