package com.agenticsystemdesign.reflection.run;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * One request to the module: its two hard limits, what it has used of them, and its trace. Every model call needs one,
 * so a call nobody pays for doesn't compile. Thread-safe: calls sent side by side share one run.
 *
 * <p>Both limits are checked before a call is sent. A call holds its worst-case cost as a reservation until it is
 * settled, so two calls in flight can't both count on the same dollars. In memory: a restart forgets it.
 */
public final class Run {

    private final String id;
    private final double budgetUsd;
    private final int maxSteps;
    private final List<TraceEvent> trace = new ArrayList<>();
    private int calls;
    private double costUsd;
    private double inFlightUsd;

    /** @throws IllegalArgumentException unless both limits are finite and above zero */
    public Run(String id, double budgetUsd, int maxSteps) {
        this.id = id;
        this.budgetUsd = positive("budgetUsd", budgetUsd);
        this.maxSteps = positive("maxSteps", maxSteps);
    }

    public String id() {
        return id;
    }

    /**
     * Claims one step and holds {@code worstCaseUsd} until the call is settled. A budget of exactly n worst cases may
     * admit only n - 1 of them: the sums are floating point, and a doubtful call is refused.
     *
     * @throws LimitException when the run has no step left, or when the call could take it past its budget; nothing
     *                        is claimed then
     */
    public synchronized void reserve(double worstCaseUsd) {
        if (calls >= maxSteps) {
            throw new LimitException(LimitException.Limit.STEPS,
                    "run %s has used its %d model calls".formatted(id, maxSteps));
        }
        double committedUsd = costUsd + inFlightUsd;
        // "Not within" instead of "over": a comparison with NaN is always false, and must refuse the call.
        if (!(committedUsd + worstCaseUsd <= budgetUsd)) {
            throw new LimitException(LimitException.Limit.BUDGET, String.format(Locale.ROOT,
                    "run %s has committed $%.6f of its $%.6f, and this call could cost $%.6f",
                    id, committedUsd, budgetUsd, worstCaseUsd));
        }
        calls++;
        inFlightUsd += worstCaseUsd;
    }

    /** Ends a reservation and charges what the call really cost. Once per {@link #reserve}, however the call ended. */
    public synchronized void settle(double reservedUsd, double chargeUsd) {
        inFlightUsd = Math.max(0, inFlightUsd - reservedUsd);
        costUsd += chargeUsd;
    }

    public synchronized void record(String kind, Map<String, Object> data) {
        trace.add(new TraceEvent(Instant.now(), kind, data));
    }

    public synchronized List<TraceEvent> trace() {
        return List.copyOf(trace);
    }

    public synchronized Totals totals() {
        return new Totals(calls, costUsd, inFlightUsd, budgetUsd, maxSteps);
    }

    /** @param inFlightUsd what the calls that haven't finished yet could still cost */
    public record Totals(int calls, double costUsd, double inFlightUsd, double budgetUsd, int maxSteps) { }

    /** A bad limit is refused, never replaced: no spend is ever over a NaN or infinite budget. */
    static <N extends Number> N positive(String name, N limit) {
        double value = limit.doubleValue();
        if (!Double.isFinite(value) || value <= 0) {
            throw new IllegalArgumentException(name + " must be a finite number above 0, not " + limit);
        }
        return limit;
    }
}
