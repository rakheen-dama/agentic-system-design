package com.agenticsystemdesign.agentsandharnesses.gateway;

import com.agenticsystemdesign.agentsandharnesses.contracts.ModelRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelTurn;

/**
 * Seam between the model activity (context package, WP2) and the gateway (WP1): one model call for one run-record
 * seq, metered, logged and held within a cost cap, retries included.
 *
 * <p>Charging: before each attempt the gateway reserves its worst case (estimated input + {@code maxOutputTokens}
 * at the model's prices). Attempts allowed = min(retry.max-attempts, what the money left covers). Earlier activity
 * attempts of the same (runId, seq) are read back from the call log and charged at worst case, so a Temporal retry
 * never spends the same allowance twice. {@link ModelTurn#costUsd()} includes every charge for the seq.
 */
public interface ModelGateway {

    /** The {@code ApplicationFailure} type the model activity throws (non-retryable) on {@link BudgetExhaustedException}. */
    String BUDGET_EXHAUSTED = "BudgetExhausted";

    /**
     * @param seq             the run-record seq the reply will be recorded at (returned in {@link ModelTurn#seq()})
     * @param activityAttempt the Temporal attempt, logged and returned in {@link ModelTurn#attempt()}
     * @param maxCostUsd      the most this seq may cost in total, every attempt included
     * @throws BudgetExhaustedException when what is left can't cover one worst-case attempt
     * @throws com.agenticsystemdesign.agentsandharnesses.contracts.ModelCallException when the provider failed in a
     *         way that may have been billed, or the no-cost retries ran out
     */
    ModelTurn call(ModelRequest request, int seq, int activityAttempt, double maxCostUsd);

    /** No attempt fits in what is left of the budget: the run must stop with BUDGET. */
    final class BudgetExhaustedException extends RuntimeException {

        public BudgetExhaustedException(String message) {
            super(message);
        }
    }
}
