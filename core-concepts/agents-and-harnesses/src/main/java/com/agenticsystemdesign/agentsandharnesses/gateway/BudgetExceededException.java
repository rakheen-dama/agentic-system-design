package com.agenticsystemdesign.agentsandharnesses.gateway;

/** The next call could take the task past its dollar cap, so it was never sent. */
public class BudgetExceededException extends RuntimeException {

    public BudgetExceededException(String runId, double committedUsd, double worstCaseUsd, double budgetUsd) {
        super("Task %s refused a model call: committed $%.4f, this call could cost up to $%.4f, budget is $%.2f"
                .formatted(runId, committedUsd, worstCaseUsd, budgetUsd));
    }
}
