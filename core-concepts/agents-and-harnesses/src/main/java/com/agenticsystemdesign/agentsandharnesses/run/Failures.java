package com.agenticsystemdesign.agentsandharnesses.run;

import com.agenticsystemdesign.agentsandharnesses.contracts.FailureTypes;
import io.temporal.common.converter.Values;
import io.temporal.failure.ActivityFailure;
import io.temporal.failure.ApplicationFailure;
import io.temporal.failure.CanceledFailure;
import io.temporal.failure.ChildWorkflowFailure;
import io.temporal.failure.TimeoutFailure;
import java.util.Optional;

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
                && FailureTypes.BUDGET_EXHAUSTED.equals(failure.getType());
    }

    /** The model wrote a tool call its provider couldn't parse: a failed call the model can fix. */
    static boolean malformedToolCall(Throwable e) {
        return e instanceof ActivityFailure && e.getCause() instanceof ApplicationFailure failure
                && FailureTypes.MODEL_TOOL_CALL_MALFORMED.equals(failure.getType());
    }

    /** Another attempt may succeed: anything but a failure its activity marked final. */
    static boolean retryable(Throwable e) {
        return !(e.getCause() instanceof ApplicationFailure failure && failure.isNonRetryable());
    }

    /** What a failed attempt reported it was charged (its failure's details), if it reported. */
    static Optional<Double> reported(Throwable e) {
        return e instanceof ActivityFailure && e.getCause() instanceof ApplicationFailure failure
                ? firstDouble(failure.getDetails()) : Optional.empty();
    }

    /**
     * The reservation an attempt declared before it spent anything (its last heartbeat's details), if it timed out:
     * its worker died, or it ran past its start-to-close.
     */
    static Optional<Double> declared(Throwable e) {
        return e instanceof ActivityFailure && e.getCause() instanceof TimeoutFailure timeout
                ? firstDouble(timeout.getLastHeartbeatDetails()) : Optional.empty();
    }

    /** One line for notes: the innermost message. */
    static String reason(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root instanceof ApplicationFailure failure ? failure.getOriginalMessage() : root.getMessage();
    }

    private static Optional<Double> firstDouble(Values details) {
        return details == null || details.getSize() == 0 ? Optional.empty()
                : Optional.ofNullable(details.get(Double.class));
    }
}
