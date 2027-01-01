package com.agenticsystemdesign.multiagentcoordination.run;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * One request to the module: its two limits, what it has used of them, and its trace. Every model call needs one,
 * so a call nobody pays for doesn't compile. Thread-safe: calls sent side by side share one run.
 *
 * <p>What holds: there are never more calls than the step cap, and a call is only admitted while what is spent, what is
 * in flight and its own estimated worst case fit the budget together. The estimate can be too low, and a call is charged
 * for every token the provider reports (its worst case, if it failed). So a run can end over its budget, by what its
 * calls in flight were underestimated; after that, nothing more is admitted. In memory: a restart forgets it.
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
     * @throws LimitException when the run has no step left, or when {@code worstCaseUsd} doesn't fit the budget;
     *                        nothing is claimed then
     */
    public synchronized void reserve(double worstCaseUsd) {
        if (calls >= maxSteps) {
            throw new LimitException(LimitException.Limit.STEPS,
                    "the run has used its %d model calls".formatted(maxSteps));
        }
        double committedUsd = costUsd + inFlightUsd;
        // "Not within" instead of "over": a comparison with NaN is always false, and must refuse the call.
        if (!(committedUsd + worstCaseUsd <= budgetUsd)) {
            throw new LimitException(LimitException.Limit.BUDGET, String.format(Locale.ROOT,
                    "the run has committed $%.6f of its $%.6f, and this call could cost $%.6f",
                    committedUsd, budgetUsd, worstCaseUsd));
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

    /** Totals and trace of one moment: read one after the other, a call could end between them. */
    public synchronized Snapshot snapshot() {
        return new Snapshot(totals(), trace());
    }

    public record Snapshot(Totals totals, List<TraceEvent> trace) { }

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
