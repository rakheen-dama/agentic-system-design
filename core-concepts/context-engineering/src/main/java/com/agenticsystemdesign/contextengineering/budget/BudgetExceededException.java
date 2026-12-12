package com.agenticsystemdesign.contextengineering.budget;

/** The next call could take the run past its dollar cap, so it was never sent. */
public class BudgetExceededException extends RuntimeException {

    /** @param committedUsd spent so far plus what calls in flight could still cost */
    public BudgetExceededException(String runId, double committedUsd, double worstCaseUsd, double budgetUsd) {
        super("Run %s refused a call: committed $%s, this call could cost up to $%s, budget is $%s"
                .formatted(runId, usd(committedUsd), usd(worstCaseUsd), usd(budgetUsd)));
    }

    private static String usd(double amount) {
        return java.math.BigDecimal.valueOf(amount).round(new java.math.MathContext(3)).stripTrailingZeros()
                .toPlainString();
    }
}
