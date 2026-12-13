package com.agenticsystemdesign.evals.grade;

public enum Verdict {
    PASS, FAIL,
    /** The check doesn't apply to this case (e.g. outcome accuracy when no payment was attempted). */
    NA,
    /** The grader couldn't decide (the judge's output didn't parse after a repair). Never counted as a pass. */
    UNGRADED
}
