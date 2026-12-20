package com.agenticsystemdesign.exceptionhandlingrecovery.gateway;

/** A model call was sent and didn't give a usable reply. The kind says what the caller can do about it. */
public class ModelException extends RuntimeException {

    public enum Kind {
        /** An outage: rate limit, server error, network failure, unreadable body. The same call may succeed later. */
        RETRYABLE,
        /** The provider refused the request itself. Sending it again won't help. */
        REJECTED,
        /** The model wrote a tool call its provider couldn't parse. Tell the model, so that it can correct itself. */
        MALFORMED_TOOL_CALL,
        /** The calling thread was interrupted: somebody no longer wants the answer. */
        CANCELLED
    }

    private final Kind kind;

    /** @param cause for debugging only: its text may name the Ollama URL, so don't log it or send it to a client */
    public ModelException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }
}
