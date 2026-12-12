package com.agenticsystemdesign.agentsandharnesses.gateway;

import java.util.HashMap;
import java.util.Map;

/**
 * The dollar cap per task, checked before every call is sent. What a task has spent comes from a durable
 * {@link Ledger} (the trace), so a crash and a new worker don't reset it; what calls in flight could still cost is
 * held here, in memory, as a reservation until the call settles.
 */
public class RunBudget {

    /** Where spend and caps are kept: the trace and the tasks table. */
    public interface Ledger {

        double spentUsd(String runId);

        double capUsd(String runId);
    }

    private final Ledger ledger;
    private final Map<String, Double> inFlight = new HashMap<>();

    public RunBudget(Ledger ledger) {
        this.ledger = ledger;
    }

    /** @throws BudgetExceededException when spent + in flight + this call's worst case would pass the cap */
    public synchronized void reserve(String runId, double worstCaseUsd) {
        double committed = ledger.spentUsd(runId) + inFlight.getOrDefault(runId, 0.0);
        double cap = ledger.capUsd(runId);
        if (committed + worstCaseUsd > cap) {
            throw new BudgetExceededException(runId, committed, worstCaseUsd, cap);
        }
        inFlight.merge(runId, worstCaseUsd, Double::sum);
    }

    /** The call settled (its cost is now in the ledger) or failed: release its reservation. */
    public synchronized void release(String runId, double reservedUsd) {
        inFlight.computeIfPresent(runId, (id, held) -> held - reservedUsd > 1e-12 ? held - reservedUsd : null);
    }
}
