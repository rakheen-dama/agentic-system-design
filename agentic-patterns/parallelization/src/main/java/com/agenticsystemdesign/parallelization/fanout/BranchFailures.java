package com.agenticsystemdesign.parallelization.fanout;

import com.agenticsystemdesign.parallelization.fanout.BranchResult.Failure;
import com.agenticsystemdesign.parallelization.fanout.BranchResult.FailureKind;
import com.agenticsystemdesign.parallelization.gateway.ModelException;
import com.agenticsystemdesign.parallelization.run.LimitException;
import java.util.Locale;

/** What an exception means when the branch that threw it was a model call. */
public final class BranchFailures {

    /** The model replied, and the reply can't be used. There is no repair call: the gap is named instead. */
    public static class UnusableAnswer extends RuntimeException {
        public UnusableAnswer(String message) {
            super(message);
        }
    }

    private BranchFailures() { }

    public static Failure classify(Throwable thrown) {
        return switch (thrown) {
            case UnusableAnswer e -> new Failure(FailureKind.UNUSABLE_ANSWER, e.getMessage());
            case LimitException e -> new Failure(FailureKind.LIMIT_REFUSED, limit(e) + " refused the call");
            case ModelException e -> new Failure(FailureKind.MODEL_ERROR, e.getMessage() + (e.getSuppressed().length > 0
                    && e.getSuppressed()[0] instanceof LimitException l ? ", and " + limit(l) + " refused a retry" : ""));
            default -> new Failure(FailureKind.INTERNAL_ERROR, thrown.toString());
        };
    }

    /** Its name only: the amounts are in the trace. */
    private static String limit(LimitException refusal) {
        return "the run's " + refusal.limit().name().toLowerCase(Locale.ROOT) + " limit";
    }
}
