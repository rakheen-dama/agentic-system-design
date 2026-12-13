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
     * votes it already has.
     *
     * @param runId the gateway run that pays for the call
     */
    Vote vote(GradingInput input, JudgeVersion version, String runId);

    /** Combines a trial's votes into one result per check: the majority decides, a split is kept for review. */
    List<CheckResult> decide(List<Vote> votes, JudgeVersion version);

    /**
     * @param verdicts    per check: PASS, FAIL, or UNGRADED when the output didn't parse after one repair
     * @param explanations per check, the judge's reason
     */
    record Vote(java.util.Map<String, Verdict> verdicts, java.util.Map<String, String> explanations,
                double costUsd) { }
}
