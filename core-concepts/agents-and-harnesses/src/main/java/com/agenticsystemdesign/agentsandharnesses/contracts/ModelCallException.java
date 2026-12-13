package com.agenticsystemdesign.agentsandharnesses.contracts;

/**
 * A model call that failed. {@link #costsNothing()} is what decides where it is retried: a response that cost
 * nothing (rate limited, overloaded, connection refused) may be retried by the gateway in-process; anything else
 * may have been billed, so it fails the activity attempt and Temporal retries it under the budget.
 */
public class ModelCallException extends RuntimeException {

    public enum Kind {
        /** 429. Costs nothing; honour {@link #retryAfterMillis()}. */
        RATE_LIMITED,
        /** 529 / 503 overloaded. Costs nothing. */
        OVERLOADED,
        /** Connection refused: the request never arrived. Costs nothing. */
        UNREACHABLE,
        /** 5xx or a timeout after the request was sent: it may have been billed. */
        SERVER_ERROR,
        /** 4xx the harness caused (bad schema, context too long): retrying won't help. */
        BAD_REQUEST,
        /**
         * The model wrote a tool call its provider couldn't parse, and the provider failed the call instead of
         * returning it (Ollama answers 500). Generation ran, so it may have been billed. The model can fix it: the
         * workflow tells it the call couldn't be parsed and takes the turn again, as for any failed call.
         */
        MALFORMED_TOOL_CALL
    }

    private final Kind kind;
    private final long retryAfterMillis;

    public ModelCallException(Kind kind, String message, long retryAfterMillis, Throwable cause) {
        super(kind + ": " + message, cause);
        this.kind = kind;
        this.retryAfterMillis = retryAfterMillis;
    }

    public ModelCallException(Kind kind, String message) {
        this(kind, message, 0, null);
    }

    public Kind kind() {
        return kind;
    }

    /** The provider's Retry-After, or 0. */
    public long retryAfterMillis() {
        return retryAfterMillis;
    }

    public boolean costsNothing() {
        return kind == Kind.RATE_LIMITED || kind == Kind.OVERLOADED || kind == Kind.UNREACHABLE;
    }

    public boolean retryable() {
        return kind != Kind.BAD_REQUEST;
    }
}
