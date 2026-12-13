package com.agenticsystemdesign.evals.budget;

import com.agenticsystemdesign.evals.gateway.ModelResponse.Usage;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A ledger per run, and the two hard limits on it: dollars ({@code agent.budget-usd}) and model calls
 * ({@code agent.max-steps}). Both are checked before a call is sent, never after, so the cap holds.
 * A call holds its worst-case cost as a reservation until it settles: two calls in flight on the same run
 * can't each see room the other is about to use. In memory: the ledger is gone after a restart.
 */
public class RunBudget {

    private final double defaultBudgetUsd;
    private final int defaultMaxSteps;
    /** The most recent runs only; one with a call in flight is never dropped. */
    static final int MAX_RUNS = 10_000;

    private final Map<String, Run> runs = new ConcurrentHashMap<>();
    private final java.util.Queue<String> order = new java.util.concurrent.ConcurrentLinkedQueue<>();

    public RunBudget(double defaultBudgetUsd, int defaultMaxSteps) {
        this.defaultBudgetUsd = defaultBudgetUsd;
        this.defaultMaxSteps = defaultMaxSteps;
    }

    /**
     * Starts a run, optionally with lower limits than the defaults. A run can never raise its own limits:
     * the caller is not the one who pays. Opening a run that exists already keeps it as it is, so several
     * requests can share one run and its totals.
     */
    public void open(String runId, Double budgetUsd, Integer maxSteps) {
        // Anything but a finite positive number (NaN, 0, negative) falls back to the default: Math.min(NaN, x) is NaN,
        // and no spend is ever "greater than NaN", which would switch the cap off.
        double budget = budgetUsd != null && Double.isFinite(budgetUsd) && budgetUsd > 0
                ? Math.min(budgetUsd, defaultBudgetUsd) : defaultBudgetUsd;
        int steps = maxSteps != null && maxSteps > 0 ? Math.min(maxSteps, defaultMaxSteps) : defaultMaxSteps;
        add(new Run(runId, budget, steps));
    }

    /**
     * Claims one step, and holds {@code worstCaseUsd} until the call settles.
     *
     * @throws StepLimitExceededException when the run has made all the calls it is allowed
     * @throws BudgetExceededException    when settled spend, other calls in flight and this one's worst case
     *                                    together could take the run past its budget
     */
    public void reserve(String runId, double worstCaseUsd) {
        // The reservation is taken inside the map's per-key lock, the same lock eviction takes: a run can't be
        // judged idle and dropped while a call is reserving on it (found in review), and once reserved it is busy.
        boolean[] created = {false};
        runs.compute(runId, (id, existing) -> {
            Run run = existing;
            if (run == null) {
                run = new Run(id, defaultBudgetUsd, defaultMaxSteps);
                created[0] = true;
            }
            run.reserve(worstCaseUsd); // throws: nothing changes, and a new run isn't added
            return run;
        });
        if (created[0]) {
            order.add(runId);
            evictIdle();
        }
    }

    /** A call finished: release its reservation and record what it actually used. */
    public void settle(String runId, double reservedUsd, Usage usage, double costUsd) {
        runs.computeIfPresent(runId, (id, run) -> {
            run.settle(reservedUsd, usage, costUsd);
            return run;
        });
    }

    /**
     * A call failed: release its reservation and charge {@code chargeUsd}: zero when nothing was generated, the
     * worst case when the provider may already have billed for part of a reply.
     */
    public void fail(String runId, double reservedUsd, double chargeUsd) {
        runs.computeIfPresent(runId, (id, run) -> {
            run.fail(reservedUsd, chargeUsd);
            return run;
        });
    }

    /** Adds a sub-run's spend to its parent, so the parent's totals and remaining budget include it. */
    public void chargeFromSubRun(String runId, double costUsd) {
        run(runId).charge(costUsd);
    }

    public Optional<RunTotals> totals(String runId) {
        return Optional.ofNullable(runs.get(runId)).map(Run::totals);
    }

    private Run run(String runId) {
        Run existing = runs.get(runId);
        return existing != null ? existing : add(new Run(runId, defaultBudgetUsd, defaultMaxSteps));
    }

    /**
     * Adds a run unless one with its id exists (that one is kept, limits and all), then forgets the oldest idle runs
     * past {@link #MAX_RUNS}. Eviction happens after the insert, never inside it.
     */
    private Run add(Run run) {
        Run prior = runs.putIfAbsent(run.id, run);
        if (prior != null) {
            return prior;
        }
        order.add(run.id);
        evictIdle();
        return run;
    }

    /** Forgets the oldest runs past {@link #MAX_RUNS}, but never one with a call in flight. */
    private void evictIdle() {
        for (int i = order.size() - MAX_RUNS; i > 0; i--) {
            String oldest = order.poll();
            if (oldest == null) {
                return;
            }
            // Checked and removed under the key's lock, the one reserve() takes.
            Run kept = runs.computeIfPresent(oldest, (id, r) -> r.totals().inFlightUsd() > 0 ? r : null);
            if (kept != null) {
                order.add(oldest); // busy: keep it
            }
        }
    }

    /** What a run has used so far, against its limits. */
    public record RunTotals(String runId, int calls, int failedCalls, long inputTokens, long outputTokens,
                            long cachedInputTokens, long reasoningTokens, double costUsd, double inFlightUsd,
                            double budgetUsd, int maxSteps) { }

    private static final class Run {

        private final String id;
        private final double budgetUsd;
        private final int maxSteps;
        private int calls;
        private int failedCalls;
        private long inputTokens;
        private long outputTokens;
        private long cachedInputTokens;
        private long reasoningTokens;
        private double costUsd;
        private double inFlightUsd;

        private Run(String id, double budgetUsd, int maxSteps) {
            this.id = id;
            this.budgetUsd = budgetUsd;
            this.maxSteps = maxSteps;
        }

        synchronized void reserve(double worstCaseUsd) {
            if (calls >= maxSteps) {
                throw new StepLimitExceededException(id, maxSteps);
            }
            if (costUsd + inFlightUsd + worstCaseUsd > budgetUsd) {
                throw new BudgetExceededException(id, costUsd + inFlightUsd, worstCaseUsd, budgetUsd);
            }
            calls++;
            inFlightUsd += worstCaseUsd;
        }

        synchronized void settle(double reservedUsd, Usage u, double cost) {
            inFlightUsd = Math.max(0, inFlightUsd - reservedUsd);
            inputTokens += u.inputTokens();
            outputTokens += u.outputTokens();
            cachedInputTokens += u.cachedInputTokens();
            reasoningTokens += u.reasoningTokens();
            costUsd += cost;
        }

        synchronized void fail(double reservedUsd, double chargeUsd) {
            inFlightUsd = Math.max(0, inFlightUsd - reservedUsd);
            failedCalls++;
            costUsd += chargeUsd;
        }

        synchronized void charge(double usd) {
            costUsd += usd;
        }

        synchronized RunTotals totals() {
            return new RunTotals(id, calls, failedCalls, inputTokens, outputTokens, cachedInputTokens,
                    reasoningTokens, costUsd, inFlightUsd, budgetUsd, maxSteps);
        }
    }
}
