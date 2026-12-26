package com.agenticsystemdesign.rag.gateway;

import java.time.Duration;

/**
 * A provider call failed. {@code retryable} is true for rate limits (429), server errors (5xx) and network
 * failures, where the same request may succeed later; false for bad requests, where it never will.
 */
public class ModelException extends RuntimeException {

    private final int status;
    private final boolean retryable;
    private final Duration retryAfter;
    private final boolean maybeBilled;
    private final boolean malformedToolCall;

    public ModelException(int status, boolean retryable, Duration retryAfter, String message, Throwable cause) {
        this(status, retryable, retryAfter, false, false, message, cause);
    }

    private ModelException(int status, boolean retryable, Duration retryAfter, boolean maybeBilled,
                           boolean malformedToolCall, String message, Throwable cause) {
        super(message, cause);
        this.status = status;
        this.retryable = retryable;
        this.retryAfter = retryAfter;
        this.maybeBilled = maybeBilled;
        this.malformedToolCall = malformedToolCall;
    }

    public ModelException(int status, boolean retryable, String message) {
        this(status, retryable, null, message, null);
    }

    /** Status 429 or 5xx can be retried; anything else is the request's own fault. */
    public static ModelException forStatus(int status, Duration retryAfter, String message) {
        boolean retryable = status == 429 || status >= 500;
        return new ModelException(status, retryable, retryAfter, message, null);
    }

    /**
     * The request may have reached the provider (a timeout, a broken or unreadable response), so it may be billed
     * even though nothing usable came back, and the budget charges it. A refused connection never reached anyone.
     */
    public static ModelException network(String message, Throwable cause) {
        return new ModelException(-1, true, null, !refusedConnection(cause), false, message, cause);
    }

    /** {@link #network} without its cause, which is only looked at: the text of an HTTP library can hold the key. */
    public static ModelException noAnswer(String message, Throwable cause) {
        return new ModelException(-1, true, null, !refusedConnection(cause), false, message, null);
    }

    /**
     * The model wrote a tool call its provider couldn't parse (Ollama answers 500 with its parser's error and no
     * reply). Not retried here: it is the model's mistake to fix, so the harness tells the model and counts it as a
     * malformed call. The model did generate the call, so the budget charges it.
     */
    public static ModelException malformedToolCall(String parserError) {
        return new ModelException(500, false, null, true, true,
                "the provider could not parse the model's tool call: " + parserError, null);
    }

    /** Whether this is {@link #malformedToolCall}, directly or as the cause of the gateway's give-up. */
    public static boolean isMalformedToolCall(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof ModelException m && m.malformedToolCall) {
                return true;
            }
        }
        return false;
    }

    private static boolean refusedConnection(Throwable cause) {
        for (Throwable t = cause; t != null; t = t.getCause()) {
            if (t instanceof java.net.ConnectException) {
                return true;
            }
        }
        return false;
    }

    /** Whether the provider may have billed this failed call (see {@link #network}). */
    public boolean maybeBilled() {
        return maybeBilled;
    }

    public int status() {
        return status;
    }

    public boolean retryable() {
        return retryable;
    }

    /** What the provider asked us to wait (a Retry-After header), or null. */
    public Duration retryAfter() {
        return retryAfter;
    }
}
