package com.agenticsystemdesign.evals.grade;

import java.util.List;

/**
 * One check's verdict on one trial.
 *
 * @param hard          a failure here blocks a change whatever the averages say
 * @param explanation   why, in a sentence: the code's finding or the judge's reason (majority side)
 * @param graderVersion {@code code@<hash>} or the judge version id: results compare only at the same grader version
 * @param votes         the judge's individual votes (empty for code checks); a split vote is flagged for review
 */
public record CheckResult(String check, Verdict verdict, boolean hard, String explanation, String graderVersion,
                          List<Verdict> votes) {

    public CheckResult {
        votes = votes == null ? List.of() : List.copyOf(votes);
    }

    public boolean split() {
        return votes.stream().distinct().count() > 1;
    }
}
