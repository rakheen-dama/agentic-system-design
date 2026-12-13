package com.agenticsystemdesign.evals.calibrate;

/**
 * Whether a judge may be relied on for a check: only through a VALIDATION calibration of that exact judge version
 * that meets the scorecard's agreement and false-pass limits.
 */
public interface JudgeTrust {

    Assessment assess(String judgeVersionId, String check);

    /**
     * @param trusted         true only when a validation measurement exists and meets the limits
     * @param agreement       share of validation items where the judge matched the human reference (null if never measured)
     * @param falsePassRate   judge PASS where people said FAIL, over the people's FAILs (null if never measured)
     * @param reason          why it is or isn't trusted, for the report
     */
    record Assessment(boolean trusted, Double agreement, Double falsePassRate, int n, String reason) { }
}
