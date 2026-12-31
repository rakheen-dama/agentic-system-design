package com.agenticsystemdesign.approvals.metered;

/** A model call failed. Our words only: no cause, and nothing that a provider or a library wrote. */
public final class ModelFailure extends RuntimeException {

    enum Kind { RATE_LIMITED, SERVER_ERROR, TIMED_OUT, INTERRUPTED, FAILED }

    private final Kind kind;

    /** @param detail the class of the library's exception, or a duration; never its message */
    ModelFailure(Kind kind, String detail) {
        super(kind + " (" + detail + ")");
        this.kind = kind;
    }

    boolean worthAnotherTry() {
        return kind == Kind.RATE_LIMITED || kind == Kind.SERVER_ERROR;
    }
}
