package com.agenticsystemdesign.contextengineering.gateway;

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

    public ModelException(int status, boolean retryable, Duration retryAfter, String message, Throwable cause) {
        this(status, retryable, retryAfter, false, message, cause);
    }

    private ModelException(int status, boolean retryable, Duration retryAfter, boolean maybeBilled, String message,
                           Throwable cause) {
        super(message, cause);
        this.status = status;
        this.retryable = retryable;
        this.retryAfter = retryAfter;
        this.maybeBilled = maybeBilled;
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
        return new ModelException(-1, true, null, !refusedConnection(cause), message, cause);
    }

    /** {@link #network} without its cause, which is only looked at: the text of an HTTP library can hold the key. */
    public static ModelException noAnswer(String message, Throwable cause) {
        return new ModelException(-1, true, null, !refusedConnection(cause), message, null);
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
