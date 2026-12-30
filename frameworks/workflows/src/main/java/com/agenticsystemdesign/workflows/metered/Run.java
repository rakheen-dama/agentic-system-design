package com.agenticsystemdesign.workflows.metered;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** One request to the app: its budget, its calls, its time, and a line for every call. Thread-safe. */
public final class Run {

    /** A call was refused before it was sent. */
    public static final class LimitReached extends RuntimeException {
        LimitReached(String why) {
            super(why);
        }
    }

    /** @param outcome OK, or what our {@link ModelFailure} says; without a reply, the tokens are null */
    public record Call(Instant at, String agent, String model, int attempt, String outcome, Integer input,
                       Integer output, double costUsd, long ms) { }

    public record Totals(int calls, double costUsd, double inFlightUsd) { }

    private final String id;
    private final AgentProperties.Limits limits;
    private final long endsAt;
    private final List<Call> trace = new ArrayList<>();
    private int calls;
    private double costUsd;
    private double inFlightUsd;

    public Run(String id, AgentProperties.Limits limits) {
        if (!(limits.budgetUsd() > 0) || Double.isInfinite(limits.budgetUsd()) || limits.maxCalls() < 1
                || !limits.maxTime().isPositive()) {
            throw new IllegalArgumentException("a run needs a budget, calls and a time above 0");
        }
        this.id = id;
        this.limits = limits;
        this.endsAt = System.nanoTime() + limits.maxTime().toNanos();
    }

    /** Claims one call and holds its worst case, or refuses it. Look, compare and claim are one step. */
    synchronized void reserve(double worstUsd) {
        if (!timeLeft().isPositive()) {
            throw new LimitReached("the run's time is up");
        }
        if (calls >= limits.maxCalls()) {
            throw new LimitReached("the run has made its " + limits.maxCalls() + " calls");
        }
        if (!(costUsd + inFlightUsd + worstUsd <= limits.budgetUsd())) { // "not within": this refuses NaN too
            throw new LimitReached("the run's budget doesn't cover this call");
        }
        calls++;
        inFlightUsd += worstUsd;
    }

    synchronized void settle(double worstUsd, Call call) {
        inFlightUsd = Math.max(0, inFlightUsd - worstUsd);
        costUsd += call.costUsd();
        trace.add(call);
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

    public synchronized List<Call> trace() {
        return List.copyOf(trace);
    }
}
