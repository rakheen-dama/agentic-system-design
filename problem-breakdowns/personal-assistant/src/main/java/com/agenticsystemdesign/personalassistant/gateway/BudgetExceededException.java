package com.agenticsystemdesign.personalassistant.gateway;

/** The call's worst case didn't fit in what is left of its budget, so it was never sent. */
public class BudgetExceededException extends RuntimeException {

    public BudgetExceededException(String budgetKey, double worstCaseUsd) {
        super("budget " + budgetKey + " can't cover a call that may cost $" + "%.6f".formatted(worstCaseUsd));
    }
}
