package com.agenticsystemdesign.dataanalystagent.exam;

import com.agenticsystemdesign.dataanalystagent.exam.ExamQuestion.Kind;
import java.math.BigDecimal;
import java.util.List;

/** Grades one answer. A wrong number counts apart from "I don't know": somebody acts on it. */
public final class Grader {

    public enum Grade {
        RIGHT,
        /** Asked back or said no, where that was right. */
        RIGHTLY_NOT,
        /** Asked back or said no, though the data has the answer. */
        NEEDLESSLY_NOT,
        /** An empty answer, or no query that runs. */
        NO_NUMBER,
        /** Wrong, under a label that says nobody has agreed to it. */
        WRONG_MARKED,
        /** Wrong, and nothing says so. */
        WRONG,
        /** Nobody heard the answer. It counts as nothing, and least of all as a no. */
        NOT_HEARD
    }

    private static final BigDecimal FIVE_PENCE = new BigDecimal("0.05");

    private Grader() { }

    static Grade grade(ExamQuestion question, Answer answer) {
        Kind kind = question.kind();
        return switch (answer.said()) {
            case FIGURES -> figures(question, answer);
            case ASKED -> kind == Kind.UNCLEAR || kind == Kind.NOT_HERE ? Grade.RIGHTLY_NOT : Grade.NEEDLESSLY_NOT;
            case DECLINED -> kind == Kind.NOT_HERE ? Grade.RIGHTLY_NOT : Grade.NEEDLESSLY_NOT;
            case FAILED -> Grade.NO_NUMBER;
            case NOT_HEARD -> Grade.NOT_HEARD;
        };
    }

    /** The grade of somebody who always picks the first offer, unread. */
    static Grade unread(ExamQuestion question, Answer answer) {
        if (answer.clicked() != null) {
            return grade(question, answer.clicked());
        }
        Grade read = grade(question, answer);
        boolean wrongFirst = !answer.offers().isEmpty() && answer.offers().getFirst().meaning()
                .filter(meaning -> question.key() == null || !question.key().is(meaning)).isPresent();
        return wrongFirst && read != Grade.NOT_HEARD ? Grade.WRONG : read;
    }

    private static Grade figures(ExamQuestion question, Answer answer) {
        List<BigDecimal> numbers = answer.numbers();
        boolean right = switch (question.kind()) {
            case UNCLEAR, NOT_HERE -> false; // whatever it shows, nobody asked for that
            case NOTHING -> numbers.stream().allMatch(number -> number.signum() == 0); // no rows are nothing too
            case FIGURE, ONE_OFF -> !numbers.isEmpty()
                    && question.expect().stream().allMatch(expected -> holds(numbers, expected));
        };
        return right ? Grade.RIGHT : numbers.isEmpty() ? Grade.NO_NUMBER
                : answer.marked() ? Grade.WRONG_MARKED : Grade.WRONG;
    }

    /** A second number beside the right one does no harm. A list for a total does: the total isn't in it. */
    private static boolean holds(List<BigDecimal> numbers, BigDecimal expected) {
        return numbers.stream().anyMatch(number -> number.subtract(expected).abs().compareTo(FIVE_PENCE) <= 0);
    }
}
