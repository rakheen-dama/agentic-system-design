package com.agenticsystemdesign.agentsandharnesses.gateway;

import com.agenticsystemdesign.agentsandharnesses.contracts.ModelRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelTurn;

/**
 * Seam between the model activity (context package) and the gateway: one attempt at a model call for one run-record
 * seq, metered, logged and held within a cost cap, its in-process retries included.
 *
 * <p>Charging is by reservation, in two steps. {@link #reserve} prices the attempt before anything is sent: one try's
 * worst case (estimated input + {@code maxOutputTokens} at the model's prices), and the tries the cap covers
 * (at most {@code agent.retry.max-attempts}). The attempt can never be charged more than that reservation, so the
 * caller can declare it (the model activity heartbeats it) before {@link Attempt#call} spends anything: an attempt
 * that never comes back is charged its reservation, never guessed at. Retrying a failed attempt is the workflow's job,
 * with what is left.
 */
public interface ModelGateway {

    /**
     * Prices one attempt. Nothing is sent and nothing is charged.
     *
     * @param maxCostUsd the most this attempt may cost, its in-process retries included
     * @throws BudgetExhaustedException when the cap can't cover one worst-case try
     * @throws com.agenticsystemdesign.agentsandharnesses.contracts.ModelCallException (BAD_REQUEST) for a request
     *         whose reply has no bound
     * @throws IllegalStateException for a model with no price
     */
    Attempt reserve(ModelRequest request, double maxCostUsd);

    /** One priced attempt. Not thread-safe: one caller makes it. */
    interface Attempt {

        /** The most this attempt can be charged: its tries times the worst case of one. */
        double reservedUsd();

        /** What this attempt has been charged so far: failed tries at their worst case, a reply at its cost. */
        double chargedUsd();

        /**
         * Makes the call, retrying in-process only failures that cost nothing (429, 529/503, connection refused).
         *
         * @param seq     the run-record seq the reply will be recorded at (returned in {@link ModelTurn#seq()})
         * @param attempt the workflow's attempt number, logged with every try
         * @return the turn; its {@link ModelTurn#costUsd()} is {@link #chargedUsd()}
         * @throws BudgetExhaustedException when the money ran out between free retries
         * @throws com.agenticsystemdesign.agentsandharnesses.contracts.ModelCallException when the provider failed in
         *         a way that may have been billed, or the free retries ran out
         */
        ModelTurn call(int seq, int attempt);
    }

    /** No attempt fits in what is left of the budget: the run must stop with BUDGET. */
    final class BudgetExhaustedException extends RuntimeException {

        public BudgetExhaustedException(String message) {
            super(message);
        }
    }
}
