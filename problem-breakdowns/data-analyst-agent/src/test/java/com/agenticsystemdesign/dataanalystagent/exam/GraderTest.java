package com.agenticsystemdesign.dataanalystagent.exam;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.dataanalystagent.catalogue.Catalogue;
import com.agenticsystemdesign.dataanalystagent.exam.Answer.Said;
import com.agenticsystemdesign.dataanalystagent.exam.Exam.Candidate;
import com.agenticsystemdesign.dataanalystagent.exam.ExamQuestion.Kind;
import com.agenticsystemdesign.dataanalystagent.exam.ExamReport.Result;
import com.agenticsystemdesign.dataanalystagent.exam.Grader.Grade;
import com.agenticsystemdesign.dataanalystagent.gate.Column;
import com.agenticsystemdesign.dataanalystagent.gate.Table;
import com.agenticsystemdesign.dataanalystagent.naive.UncheckedSql;
import com.agenticsystemdesign.dataanalystagent.read.Meaning;
import com.agenticsystemdesign.dataanalystagent.read.Offer;
import com.agenticsystemdesign.dataanalystagent.read.Period;
import com.agenticsystemdesign.dataanalystagent.read.Place;
import com.agenticsystemdesign.dataanalystagent.read.Split;
import com.agenticsystemdesign.dataanalystagent.support.Readers;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** "Is it any good?" has one number that matters most: how often it is wrong and sounds right. */
class GraderTest {

    @Test
    void aWrongNumberCountsApartFromAQuestion() {
        assertThat(grade(Kind.FIGURE, figures("23771.80"))).isEqualTo(Grade.RIGHT);
        assertThat(grade(Kind.FIGURE, figures("23771.7951", "7"))).as("beside another").isEqualTo(Grade.RIGHT);
        assertThat(grade(Kind.FIGURE, figures("43004.00"))).isEqualTo(Grade.WRONG);
        assertThat(grade(Kind.FIGURE, new Answer(Said.FIGURES, List.of(BigDecimal.TEN), true, "", List.of(), null)))
                .as("wrong, and it says that it may be").isEqualTo(Grade.WRONG_MARKED);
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

    /** A desk that shows its offers can be read with care, or not. */
    @Test
    void whoeverClicksUnreadIsCountedToo() {
        ExamQuestion clear = question(Kind.FIGURE);
        Answer second = shown(figures("23771.80"), Split.CINEMA, Split.NONE);
        assertThat(Grader.grade(clear, second)).as("the careful one picked the second").isEqualTo(Grade.RIGHT);
        assertThat(Grader.unread(clear, second)).isEqualTo(Grade.WRONG);
        assertThat(Grader.unread(clear, shown(figures("23771.80"), Split.NONE))).isEqualTo(Grade.RIGHT);

        ExamQuestion sunday = new ExamQuestion("q", Kind.FIGURE, "?", clear.expect(), new ExamQuestion.Key("takings", null,
                null, Split.NONE, LocalDate.of(2026, 4, 12), LocalDate.of(2026, 4, 12)));
        assertThat(Grader.unread(sunday, shown(figures("23771.80"), Split.NONE))).as("other days").isEqualTo(Grade.WRONG);

        Answer notClicked = shown(said(Said.ASKED), Split.NONE);
        for (Kind kind : List.of(Kind.UNCLEAR, Kind.NOT_HERE)) {
            ExamQuestion noFigure = new ExamQuestion("q", kind, "?", List.of(), null);
            assertThat(Grader.grade(noFigure, notClicked)).isEqualTo(Grade.RIGHTLY_NOT);
            assertThat(Grader.unread(noFigure, notClicked)).as(kind.name()).isEqualTo(Grade.WRONG);
        }
        ExamQuestion oneOff = new ExamQuestion("q", Kind.ONE_OFF, "?", List.of(new BigDecimal("352")), null);
        assertThat(Grader.unread(oneOff, shown(figures("352"), Split.NONE))).as("an agreed figure for another question")
                .isEqualTo(Grade.WRONG);
        assertThat(Grader.unread(oneOff, shown(figures("352")))).as("only a query was offered").isEqualTo(Grade.RIGHT);
        Answer query = shown(said(Said.ASKED)).unread(Answer.of(new UncheckedSql.Reply(UncheckedSql.Reply.Said.ROWS, "SELECT 5",
                new Table(List.of(new Column("n", "int4")), List.of(List.of(5)), false), null)));
        ExamQuestion unclear = new ExamQuestion("q", Kind.UNCLEAR, "?", List.of(), null);
        assertThat(Grader.grade(unclear, query)).isEqualTo(Grade.RIGHTLY_NOT);
        assertThat(Grader.unread(unclear, query)).as("whoever clicks the query gets a number").isEqualTo(Grade.WRONG);
        assertThat(Grader.unread(clear, shown(Answer.notHeard("no model"), Split.CINEMA))).isEqualTo(Grade.NOT_HEARD);
    }

    /** The answer of a desk that first showed a takings figure for each of these groupings, and then the query. */
    private static Answer shown(Answer answer, Split... first) {
        List<Offer> offers = Stream.concat(Stream.of(first).map(split -> Optional.of(new Meaning(
                new Catalogue().figure("takings"), new Place(Optional.empty(), Readers.CINEMAS), Optional.empty(), split,
                new Period(LocalDate.of(2026, 4, 11), LocalDate.of(2026, 4, 12))))), Stream.of(Optional.<Meaning>empty()))
                .map(meaning -> new Offer(UUID.randomUUID(), meaning, List.of())).toList();
        return new Answer(answer.said(), answer.numbers(), answer.marked(), answer.why(), offers, null);
    }

    @Test
    void theReportShowsWhichWrongNumbersSayThatTheyMayBe() {
        Answer marked = new Answer(Said.FIGURES, List.of(BigDecimal.TEN), true, "", List.of(), null);
        ExamReport report = report(3, result(Candidate.CLEAN_SQL, figures("23771.80")),
                result(Candidate.CLEAN_SQL, figures("1")), result(Candidate.CLEAN_SQL, figures("2")),
                result(Candidate.DESK, marked), result(Candidate.DESK, said(Said.ASKED)),
                result(Candidate.DESK, shown(figures("23771.80"), Split.CINEMA, Split.NONE)));
        assertThat(report.isComplete()).isTrue();
        assertThat(report.text()).isEqualTo("""
                                                      Asked back or said no      No        WRONG NUMBER
                3 questions                      Right  rightly  needlessly  number  marked as such  nothing says so
                SQL over the clean tables            1        0           0       0               0                2
                The desk, offers read perfectly      1        0           1       0               1                0
                The desk, first offer unread         0        0           1       0               1                1
                Of the desk's 1 right ones, 1 needed a click. Its rivals get none.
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
        return new Result(candidate, question, answer, Grader.grade(question, answer),
                Grader.unread(question, answer));
    }

    private static Grade grade(Kind kind, Answer answer) {
        return Grader.grade(question(kind), answer);
    }

    private static ExamQuestion question(Kind kind) {
        return new ExamQuestion("q", kind, "?", List.of(new BigDecimal("23771.80")), new ExamQuestion.Key("takings", null,
                null, Split.NONE, LocalDate.of(2026, 4, 11), LocalDate.of(2026, 4, 12)));
    }

    private static Answer figures(String... numbers) {
        return new Answer(Said.FIGURES, Stream.of(numbers).map(BigDecimal::new).toList(), false, "", List.of(), null);
    }

    private static Answer said(Said said) {
        return new Answer(said, List.of(), false, "", List.of(), null);
    }
}
