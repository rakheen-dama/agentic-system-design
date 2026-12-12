package com.agenticsystemdesign.agentsandharnesses.run;

import com.agenticsystemdesign.agentsandharnesses.gateway.ModelGateway;
import io.temporal.failure.ActivityFailure;
import io.temporal.failure.ApplicationFailure;
import io.temporal.failure.CanceledFailure;
import io.temporal.failure.ChildWorkflowFailure;

/** Reads what a failed activity or child workflow tells the workflow. */
final class Failures {

    private Failures() {
    }

    /** The scope it ran in was cancelled (hard deadline or a cancelled run), rather than the work failing. */
    static boolean cancelled(Throwable e) {
        if (e instanceof CanceledFailure) {
            return true;
        }
        return (e instanceof ActivityFailure || e instanceof ChildWorkflowFailure)
                && e.getCause() instanceof CanceledFailure;
    }

    /** The model activity found no attempt fits in what is left of the budget. */
    static boolean budgetExhausted(Throwable e) {
        return e instanceof ActivityFailure && e.getCause() instanceof ApplicationFailure failure
                && ModelGateway.BUDGET_EXHAUSTED.equals(failure.getType());
    }

    /** One line for notes: the innermost message. */
    static String reason(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root instanceof ApplicationFailure failure ? failure.getOriginalMessage() : root.getMessage();
    }
}
