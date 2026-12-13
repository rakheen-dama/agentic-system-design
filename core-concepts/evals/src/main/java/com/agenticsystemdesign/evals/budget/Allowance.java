package com.agenticsystemdesign.evals.budget;

import java.util.Locale;
import java.util.Optional;

/**
 * One budget over many gateway runs: an attribution, or a calibration measurement. Each model call (an agent rerun,
 * a judge vote) gets its own gateway run, opened at what is left of the allowance, so the gateway enforces the cap
 * call by call (and each run keeps the gateway's per-run limits too). What a run spent is charged here when it ends,
 * so the total never passes {@code limitUsd}. Once it is used up or stopped, nothing more is opened.
 *
 * <p>For one thread: the work it pays for runs one call at a time.
 */
public final class Allowance {

    private final RunBudget budget;
    private final String id;
    private final double limitUsd;
    private double spentUsd;
    private String stoppedReason;

    /** @param id the prefix of every gateway run it opens, e.g. {@code run-1/attribution/1a2b3c4d} */
    public Allowance(RunBudget budget, String id, double limitUsd) {
        this.budget = budget;
        this.id = id;
        this.limitUsd = limitUsd;
    }

    /** A gateway run for one piece of work, capped at what is left; empty once the allowance is used up or stopped. */
    public Optional<String> open(String name) {
        double left = limitUsd - spentUsd;
        if (stoppedReason == null && !(left > 0)) {
            stop(String.format(Locale.ROOT, "budget: the $%.4f allowance is spent", limitUsd));
        }
        if (stoppedReason != null) {
            return Optional.empty();
        }
        String runId = id + "/" + name;
        budget.open(runId, left, null);
        return Optional.of(runId);
    }

    /** Charges what the gateway run spent to the allowance. */
    public void close(String runId) {
        spentUsd += budget.totals(runId).map(RunBudget.RunTotals::costUsd).orElse(0.0);
    }

    /** A call was refused by its cap: open nothing more. The first reason is kept. */
    public void stop(String reason) {
        if (stoppedReason == null) {
            stoppedReason = reason;
        }
    }

    public boolean stopped() {
        return stoppedReason != null;
    }

    /** Why it stopped, or null while it is still open. */
    public String stoppedReason() {
        return stoppedReason;
    }

    public double spentUsd() {
        return spentUsd;
    }
}
