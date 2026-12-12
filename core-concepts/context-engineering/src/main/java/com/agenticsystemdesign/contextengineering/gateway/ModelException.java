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

    public ModelException(int status, boolean retryable, Duration retryAfter, String message, Throwable cause) {
        super(message, cause);
        this.status = status;
        this.retryable = retryable;
        this.retryAfter = retryAfter;
    }

    public ModelException(int status, boolean retryable, String message) {
        this(status, retryable, null, message, null);
    }

    /** Status 429 or 5xx can be retried; anything else is the request's own fault. */
    public static ModelException forStatus(int status, Duration retryAfter, String message) {
        boolean retryable = status == 429 || status >= 500;
        return new ModelException(status, retryable, retryAfter, message, null);
    }

    public static ModelException network(String message, Throwable cause) {
        return new ModelException(-1, true, null, message, cause);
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
