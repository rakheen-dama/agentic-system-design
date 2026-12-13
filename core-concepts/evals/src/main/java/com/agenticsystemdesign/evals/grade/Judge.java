package com.agenticsystemdesign.evals.grade;

import java.util.List;

/**
 * The LLM judge: grades the checks that need interpretation ({@link Checks#JUDGE}) against evidence from the
 * trial's world, with several votes per check.
 */
public interface Judge {

    /** The judge configured in application.yaml (model, rubric, temperature, votes). */
    JudgeVersion current();

    /**
     * One vote: every judge check, graded once. Votes are separate calls so a resumed grading phase can skip the
     * votes it already has. A call the gateway refuses for its run's budget or step cap doesn't throw: the vote comes
     * back {@link Vote#refused()}, UNGRADED on every check, carrying what the vote had spent before the refusal.
     * Other model failures propagate.
     *
     * @param runId the gateway run that pays for the call (and caps it)
     */
    Vote vote(GradingInput input, JudgeVersion version, String runId);

    /** Combines a trial's votes into one result per check: the majority decides, a split is kept for review. */
    List<CheckResult> decide(List<Vote> votes, JudgeVersion version);

    /**
     * @param verdicts     per check: PASS, FAIL, or UNGRADED when the output didn't parse after one repair
     * @param explanations per check, the judge's reason
     * @param costUsd      what this vote's calls cost, a refused vote's included
     * @param refused      the gateway refused a call of this vote (budget or step cap): every check is UNGRADED
     */
    record Vote(java.util.Map<String, Verdict> verdicts, java.util.Map<String, String> explanations,
                double costUsd, boolean refused) {

        public Vote(java.util.Map<String, Verdict> verdicts, java.util.Map<String, String> explanations,
                    double costUsd) {
            this(verdicts, explanations, costUsd, false);
        }
    }
}
