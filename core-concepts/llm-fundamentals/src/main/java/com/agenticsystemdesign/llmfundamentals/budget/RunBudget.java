package com.agenticsystemdesign.llmfundamentals.budget;

import com.agenticsystemdesign.llmfundamentals.gateway.ModelResponse;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A ledger per run, and the two hard limits on it: dollars ({@code agent.budget-usd}) and model calls
 * ({@code agent.max-steps}). Both are checked before a call is sent, never after, so the cap holds.
 * In memory: the ledger is gone after a restart.
 */
public class RunBudget {

    private final double defaultBudgetUsd;
    private final int defaultMaxSteps;
    private final Map<String, Run> runs = new ConcurrentHashMap<>();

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
        runs.putIfAbsent(runId, new Run(runId, budget, steps));
    }

    /**
     * Claims one step for a call that could cost up to {@code worstCaseUsd}.
     *
     * @throws StepLimitExceededException when the run has made all the calls it is allowed
     * @throws BudgetExceededException    when this call could take the run past its budget
     */
    public void reserve(String runId, double worstCaseUsd) {
        run(runId).reserve(worstCaseUsd);
    }

    public void record(String runId, ModelResponse response) {
        run(runId).record(response);
    }

    public void recordFailure(String runId) {
        run(runId).recordFailure();
    }

    /** Charges spend that has no usage report, e.g. a call that failed after the provider had started billing. */
    public void recordSpend(String runId, double usd) {
        run(runId).recordSpend(usd);
    }

    public Optional<RunTotals> totals(String runId) {
        return Optional.ofNullable(runs.get(runId)).map(Run::totals);
    }

    private Run run(String runId) {
        return runs.computeIfAbsent(runId, id -> new Run(id, defaultBudgetUsd, defaultMaxSteps));
    }

    /** What a run has used so far, against its limits. */
    public record RunTotals(String runId, int calls, int failedCalls, long inputTokens, long outputTokens,
                            long cachedInputTokens, long reasoningTokens, double costUsd, double budgetUsd,
                            int maxSteps) { }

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

        private Run(String id, double budgetUsd, int maxSteps) {
            this.id = id;
            this.budgetUsd = budgetUsd;
            this.maxSteps = maxSteps;
        }

        synchronized void reserve(double worstCaseUsd) {
            if (calls >= maxSteps) {
                throw new StepLimitExceededException(id, maxSteps);
            }
            if (costUsd + worstCaseUsd > budgetUsd) {
                throw new BudgetExceededException(id, costUsd, worstCaseUsd, budgetUsd);
            }
            calls++;
        }

        synchronized void record(ModelResponse r) {
            inputTokens += r.usage().inputTokens();
            outputTokens += r.usage().outputTokens();
            cachedInputTokens += r.usage().cachedInputTokens();
            reasoningTokens += r.usage().reasoningTokens();
            costUsd += r.costUsd();
        }

        synchronized void recordFailure() {
            failedCalls++;
        }

        synchronized void recordSpend(double usd) {
            costUsd += usd;
        }

        synchronized RunTotals totals() {
            return new RunTotals(id, calls, failedCalls, inputTokens, outputTokens, cachedInputTokens,
                    reasoningTokens, costUsd, budgetUsd, maxSteps);
        }
    }
}
