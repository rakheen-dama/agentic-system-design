package com.agenticsystemdesign.agentsandharnesses.gateway;

import com.agenticsystemdesign.agentsandharnesses.contracts.TraceEvent;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * The gateway's money rules, kept pure so they can be read and tested on their own.
 *
 * <p>Guarantee: an attempt only starts if its worst case still fits in what is left of the seq's cap, after every
 * earlier attempt of that seq (in this process or a dead one) has been charged.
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

    /**
     * What earlier activity attempts of one seq already cost, or may still cost. Called before the running attempt
     * logs anything, so every row already logged for the seq is earlier spend, whatever its attempt number (a
     * Temporal reset starts again at attempt 1).
     *
     * <p>Each row is charged what it says (failed tries were logged at worst case). An attempt that didn't log how it
     * ended (no rows below the running attempt's number, or its last try was retried in-process) may still be
     * running: its worker died, or its activity timed out while the thread went on. It is charged every try it could
     * still start, at worst case.
     *
     * @param callsForSeq     the call log's MODEL_CALL rows for this (run, seq)
     * @param activityAttempt the attempt now running
     * @param worstCaseUsd    the worst case of one try of this request
     * @param maxTries        the most tries one attempt makes ({@code agent.retry.max-attempts})
     */
    public static double earlierCharges(List<TraceEvent> callsForSeq, int activityAttempt, double worstCaseUsd,
                                        int maxTries) {
        double total = callsForSeq.stream().mapToDouble(TraceEvent::costUsd).sum();
        Map<Integer, List<TraceEvent>> byAttempt = callsForSeq.stream()
                .collect(Collectors.groupingBy(TraceEvent::attempt, TreeMap::new, Collectors.toList()));
        for (int attempt = 1; attempt < activityAttempt; attempt++) {
            if (!byAttempt.containsKey(attempt)) {
                total += maxTries * worstCaseUsd; // left no row: died (or is still stuck) in its first try
            }
        }
        for (List<TraceEvent> rows : byAttempt.values()) {
            if (CallLog.RETRIED.equals(rows.getLast().status())) {
                total += Math.max(1, maxTries - rows.size()) * worstCaseUsd;
            }
        }
        return total;
    }

    /** Exponential backoff for the n-th in-process retry (1-based), capped. */
    public static long backoffMillis(int retry, long baseMillis, long maxMillis) {
        long delay = baseMillis << Math.min(retry - 1, 20);
        return Math.min(delay, maxMillis);
    }
}
