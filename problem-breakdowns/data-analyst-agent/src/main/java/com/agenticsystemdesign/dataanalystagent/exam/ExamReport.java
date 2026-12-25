package com.agenticsystemdesign.dataanalystagent.exam;

import com.agenticsystemdesign.dataanalystagent.exam.Exam.Candidate;
import com.agenticsystemdesign.dataanalystagent.exam.Grader.Grade;
import java.util.List;
import java.util.stream.Stream;

/** @param planned how many questions there are; fewer were asked if one answer wasn't heard */
public record ExamReport(List<Candidate> candidates, int planned, List<Result> results) {

    /** @param unread the grade of somebody who picks the first offer without reading it */
    public record Result(Candidate candidate, ExamQuestion question, Answer answer, Grade grade, Grade unread) {

        /** The careless person's click may be the one that nobody heard. */
        boolean isHeard() {
            return grade != Grade.NOT_HEARD && unread != Grade.NOT_HEARD;
        }
    }

    private static final String ROW = "%-32s%6s%9s%12s%8s%16s%17s%n";
    private static final List<Grade> COLUMNS = List.of(Grade.RIGHT, Grade.RIGHTLY_NOT, Grade.NEEDLESSLY_NOT,
            Grade.NO_NUMBER, Grade.WRONG_MARKED, Grade.WRONG);

    public boolean isComplete() {
        return results.size() == planned * candidates.size() && results.stream().allMatch(Result::isHeard);
    }

    public String text() {
        if (!isComplete()) {
            Answer last = results.getLast().answer();
            return "INCOMPLETE, so nothing is counted: " + (last.clicked() == null ? last : last.clicked()).why() + "\n";
        }
        StringBuilder text = new StringBuilder(" ".repeat(38) + "Asked back or said no      No        WRONG NUMBER\n");
        text.append(ROW.formatted(planned + " questions", "Right", "rightly", "needlessly", "number", "marked as such",
                "nothing says so"));
        for (Candidate candidate : candidates) {
            List<Result> own = results.stream().filter(result -> result.candidate() == candidate).toList();
            if (candidate != Candidate.DESK) {
                text.append(row(candidate.title, own.stream().map(Result::grade).toList()));
                continue;
            }
            text.append(row("The desk, offers read perfectly", own.stream().map(Result::grade).toList()));
            text.append(row("The desk, first offer unread", own.stream().map(Result::unread).toList()));
            List<Result> right = own.stream().filter(result -> result.grade() == Grade.RIGHT).toList();
            text.append("Of the desk's %d right ones, %d needed a click. Its rivals get none.%n".formatted(right.size(),
                    right.stream().filter(result -> !result.answer().offers().isEmpty()).count()));
        }
        return text.toString();
    }

    private static String row(String title, List<Grade> grades) {
        return ROW.formatted(Stream.concat(Stream.of(title), COLUMNS.stream()
                .map(column -> grades.stream().filter(column::equals).count())).toArray());
    }
}
