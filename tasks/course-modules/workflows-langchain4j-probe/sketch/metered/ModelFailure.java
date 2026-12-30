package com.agenticsystemdesign.workflows.metered;

/** A model call failed. Our words only: no cause, and nothing that a provider or a library wrote. */
public final class ModelFailure extends RuntimeException {

    public enum Kind { RATE_LIMITED, SERVER_ERROR, TIMED_OUT, INTERRUPTED, FAILED }

    private final Kind kind;

    ModelFailure(Kind kind, String className) {
        super(kind + " (" + className + ")");
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }

    boolean worthAnotherTry() {
        return kind == Kind.RATE_LIMITED || kind == Kind.SERVER_ERROR;
    }
}
