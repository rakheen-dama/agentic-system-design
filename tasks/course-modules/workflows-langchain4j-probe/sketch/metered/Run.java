package com.agenticsystemdesign.workflows.metered;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** One request to the app: its budget, its number of calls, its time, and its trace. Thread-safe. */
public final class Run {

    /** A call was refused before it was sent. */
    public static final class LimitReached extends RuntimeException {
        LimitReached(String why) {
            super(why);
        }
    }

    public record Totals(int calls, double costUsd, double inFlightUsd) { }

    private final String id;
    private final double budgetUsd;
    private final int maxCalls;
    private final long endsAt;
    private final List<Map<String, Object>> trace = new ArrayList<>();
    private int calls;
    private double costUsd;
    private double inFlightUsd;

    public Run(String id, double budgetUsd, int maxCalls, Duration maxTime) {
        if (!(budgetUsd > 0) || Double.isInfinite(budgetUsd) || maxCalls < 1 || !maxTime.isPositive()) {
            throw new IllegalArgumentException("a run needs a budget, a number of calls and a time, all above 0");
        }
        this.id = id;
        this.budgetUsd = budgetUsd;
        this.maxCalls = maxCalls;
        this.endsAt = System.nanoTime() + maxTime.toNanos();
    }

    /** Claims one call and holds its worst case, or refuses it. Look, compare and claim are one step. */
    synchronized void reserve(double worstUsd) {
        if (timeLeft().isNegative() || timeLeft().isZero()) {
            throw new LimitReached("the run's time is up");
        }
        if (calls >= maxCalls) {
            throw new LimitReached("the run has made its " + maxCalls + " calls");
        }
        if (!(costUsd + inFlightUsd + worstUsd <= budgetUsd)) { // "not within", so that NaN is refused too
            throw new LimitReached("the run's budget doesn't cover this call");
        }
        calls++;
        inFlightUsd += worstUsd;
    }

    synchronized void settle(double worstUsd, double chargeUsd, Map<String, Object> event) {
        inFlightUsd = Math.max(0, inFlightUsd - worstUsd);
        costUsd += chargeUsd;
        record(event);
    }

    public synchronized void record(Map<String, Object> event) {
        Map<String, Object> entry = new LinkedHashMap<>(Map.of("at", Instant.now()));
        entry.putAll(event);
        trace.add(entry);
    }

    Duration timeLeft() {
        return Duration.ofNanos(endsAt - System.nanoTime());
    }

    public String id() {
        return id;
    }

    public synchronized Totals totals() {
        return new Totals(calls, costUsd, inFlightUsd);
    }

    public synchronized List<Map<String, Object>> trace() {
        return List.copyOf(trace);
    }
}
