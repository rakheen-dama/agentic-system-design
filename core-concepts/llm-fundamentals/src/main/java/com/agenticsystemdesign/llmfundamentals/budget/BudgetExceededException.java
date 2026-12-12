package com.agenticsystemdesign.llmfundamentals.budget;

/** The next call could take the run past its dollar cap, so it was never sent. */
public class BudgetExceededException extends RuntimeException {

    public BudgetExceededException(String runId, double spentUsd, double worstCaseUsd, double budgetUsd) {
        super("Run %s refused a call: spent $%s, this call could cost up to $%s, budget is $%s"
                .formatted(runId, usd(spentUsd), usd(worstCaseUsd), usd(budgetUsd)));
    }

    private static String usd(double amount) {
        return java.math.BigDecimal.valueOf(amount).round(new java.math.MathContext(3)).stripTrailingZeros()
                .toPlainString();
    }
}
