package com.agenticsystemdesign.incidentinvestigationagent.gateway;

import java.time.Duration;

/**
 * A provider call failed. {@code retryable} is true for rate limits (429), server errors (5xx) and network failures,
 * where the same request may succeed later; false for bad requests, where it never will.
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

    /** Status 429 or 5xx can be retried; anything else is the request's own fault. */
    public static ModelException forStatus(int status, String message) {
        return new ModelException(status, status == 429 || status >= 500, null, message, null);
    }

    /** The provider answered and billed the call, but the answer can't be used (a refusal). Not retried. */
    public static ModelException billed(int status, String message) {
        return new ModelException(status, false, null, true, false, message, null);
    }

    /**
     * The request may have reached the provider (a timeout, a broken or unreadable response), so it may be billed
     * even though nothing usable came back. A refused connection never reached anyone.
     */
    public static ModelException network(String message, Throwable cause) {
        return new ModelException(-1, true, null, !refusedConnection(cause), false, message, cause);
    }

    /** {@link #network} without its cause, which is only looked at: the text of an HTTP library can hold the key. */
    public static ModelException noAnswer(String message, Throwable cause) {
        return new ModelException(-1, true, null, !refusedConnection(cause), false, message, null);
    }

    /**
     * The model wrote a tool call its provider couldn't parse (Ollama answers with its parser's error and no reply,
     * seen live in agents-and-harnesses). Not retried by the gateway: it is the model's mistake to fix, so the harness
     * tells the model and counts it toward the repair limit.
     */
    public static ModelException malformedToolCall(String parserError) {
        return new ModelException(500, false, null, true, true,
                "the provider could not parse the model's tool call: " + parserError, null);
    }

    /**
     * The same failure (status, retryable, retry-after kept), marked possibly billed: the provider had already sent
     * output when it failed (an error mid-stream), so the call is charged its reservation, never $0.
     */
    public ModelException possiblyBilled() {
        return new ModelException(status, retryable, retryAfter, true, malformedToolCall, getMessage(), getCause());
    }

    /** Whether this is {@link #malformedToolCall}, directly or as a cause. */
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
