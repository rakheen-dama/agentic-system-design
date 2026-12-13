package com.agenticsystemdesign.agentsandharnesses.gateway;

/**
 * The gateway's money rules, kept pure so they can be read and tested on their own.
 *
 * <p>Guarantee: a try only starts if its worst case still fits in what is left of the attempt's cap. (Earlier
 * attempts are the workflow's to charge: it gives each attempt what is left after them.)
 */
public final class BudgetMath {

    /** Doubles don't divide exactly (0.003 / 0.001 = 2.9999...): a hair of slack so an exact fit counts. */
    private static final double EPSILON = 1e-9;

    private BudgetMath() {
    }

    /** Attempts allowed = min(maxAttempts, how many worst cases the money left covers). */
    public static int attemptsAllowed(double leftUsd, double worstCaseUsd, int maxAttempts) {
        if (leftUsd < 0) {
            return 0;
        }
        if (worstCaseUsd <= 0) {
            return maxAttempts;
        }
        long affordable = (long) Math.floor(leftUsd / worstCaseUsd + EPSILON);
        return (int) Math.min(maxAttempts, affordable);
    }

    /** Exponential backoff for the n-th in-process retry (1-based), capped. */
    public static long backoffMillis(int retry, long baseMillis, long maxMillis) {
        long delay = baseMillis << Math.min(retry - 1, 20);
        return Math.min(delay, maxMillis);
    }
}
