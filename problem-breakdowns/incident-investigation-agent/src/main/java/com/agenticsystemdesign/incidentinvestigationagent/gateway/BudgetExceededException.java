package com.agenticsystemdesign.incidentinvestigationagent.gateway;

/**
 * The call was never sent: the investigation's budget row refused the reservation. {@link #reason()} says why
 * (the money left, the model-call count, or the budget is closed by the hard limit).
 */
public class BudgetExceededException extends RuntimeException {

    public enum Reason { MONEY, MODEL_CALLS, CLOSED, NO_BUDGET }

    private final Reason reason;

    public BudgetExceededException(String investigationId, Reason reason, double worstCaseUsd) {
        super("budget of %s refused a call that may cost $%.6f: %s".formatted(investigationId, worstCaseUsd, reason));
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
