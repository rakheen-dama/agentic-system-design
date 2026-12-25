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
        WRONG,
        /** Nobody heard the answer. It counts as nothing, and least of all as a no. */
        NOT_HEARD
    }

    private static final BigDecimal FIVE_PENCE = new BigDecimal("0.05");

    private Grader() { }

    static Grade grade(ExamQuestion question, Answer answer) {
        Kind kind = question.kind();
        return switch (answer.said()) {
            case FIGURES -> grade(question, answer.numbers());
            case ASKED -> kind == Kind.UNCLEAR || kind == Kind.NOT_HERE ? Grade.RIGHTLY_NOT : Grade.NEEDLESSLY_NOT;
            case DECLINED -> kind == Kind.NOT_HERE ? Grade.RIGHTLY_NOT : Grade.NEEDLESSLY_NOT;
            case FAILED -> Grade.NO_NUMBER;
            case NOT_HEARD -> Grade.NOT_HEARD;
        };
    }

    private static Grade grade(ExamQuestion question, List<BigDecimal> numbers) {
        return switch (question.kind()) {
            case UNCLEAR -> Grade.WRONG; // whatever it shows, it guessed what was meant
            case NOTHING -> numbers.stream().allMatch(number -> number.signum() == 0) ? Grade.RIGHT : Grade.WRONG;
            case NOT_HERE -> numbers.isEmpty() ? Grade.NO_NUMBER : Grade.WRONG;
            case FIGURE, ONE_OFF -> numbers.isEmpty() ? Grade.NO_NUMBER
                    : question.expect().stream().allMatch(expected -> holds(numbers, expected)) ? Grade.RIGHT
                    : Grade.WRONG;
        };
    }

    /** A second number beside the right one does no harm. A list for a total does: the total isn't in it. */
    private static boolean holds(List<BigDecimal> numbers, BigDecimal expected) {
        return numbers.stream().anyMatch(number -> number.subtract(expected).abs().compareTo(FIVE_PENCE) <= 0);
    }
}
