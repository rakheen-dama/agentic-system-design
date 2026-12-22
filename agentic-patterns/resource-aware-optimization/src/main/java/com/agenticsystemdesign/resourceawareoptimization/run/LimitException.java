package com.agenticsystemdesign.resourceawareoptimization.run;

/** A model call was refused before it was sent: it cost nothing, and it isn't one of the run's steps. */
public class LimitException extends RuntimeException {

    public enum Limit {
        /** The run has made every model call it may make. */
        STEPS,
        /** The call's estimated worst case doesn't fit what is left of the run's dollar budget. */
        BUDGET,
        /** The input plus the room for the reply doesn't fit the model's context window. */
        CONTEXT
    }

    private final Limit limit;

    public LimitException(Limit limit, String message) {
        super(message);
        this.limit = limit;
    }

    public Limit limit() {
        return limit;
    }
}
