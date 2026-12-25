package com.agenticsystemdesign.dataanalystagent.exam;

import com.agenticsystemdesign.dataanalystagent.exam.Exam.Candidate;
import com.agenticsystemdesign.dataanalystagent.exam.Grader.Grade;
import java.util.List;
import java.util.function.Predicate;

/** @param planned how many questions there are; fewer were asked if one answer wasn't heard */
public record ExamReport(List<Candidate> candidates, int planned, List<Result> results) {

    public record Result(Candidate candidate, ExamQuestion question, Answer answer, Grade grade) {

        /** Whether the answer itself says that nobody has agreed to it, as the desk's one-off queries do. */
        boolean isMarked() {
            return candidate == Candidate.DESK && !answer.official();
        }
    }

    private static final String ROW = "%-28s%6s%10s%13s%9s%17s%18s%n";

    public boolean isComplete() {
        return results.size() == planned * candidates.size()
                && results.stream().noneMatch(result -> result.grade() == Grade.NOT_HEARD);
    }

    public String text() {
        if (!isComplete()) {
            return "INCOMPLETE, so nothing is counted: " + results.getLast().answer().why() + "\n";
        }
        StringBuilder text = new StringBuilder();
        text.append(" ".repeat(34) + "Asked back or said no       No        WRONG NUMBER\n");
        text.append(ROW.formatted(planned + " questions", "Right", "rightly", "needlessly", "number", "marked as such",
                "nothing says so"));
        for (Candidate candidate : candidates) {
            text.append(ROW.formatted(candidate.title, count(candidate, Grade.RIGHT),
                    count(candidate, Grade.RIGHTLY_NOT), count(candidate, Grade.NEEDLESSLY_NOT),
                    count(candidate, Grade.NO_NUMBER), count(candidate, Grade.WRONG, Result::isMarked),
                    count(candidate, Grade.WRONG, result -> !result.isMarked())));
        }
        return text.toString();
    }

    private long count(Candidate candidate, Grade grade) {
        return count(candidate, grade, result -> true);
    }

    private long count(Candidate candidate, Grade grade, Predicate<Result> which) {
        return results.stream().filter(result -> result.candidate() == candidate && result.grade() == grade)
                .filter(which).count();
    }
}
