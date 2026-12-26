package com.agenticsystemdesign.memory.gateway;

/** A model call was sent and didn't give a usable reply. The kind says what the caller can do about it. */
public class ModelException extends RuntimeException {

    public enum Kind {
        /** An outage: rate limit, server error, network failure, unreadable body. The same call may succeed later. */
        RETRYABLE,
        /** The provider refused the request itself. Sending it again won't help. */
        REJECTED,
        /** It answered, but the reply is cut off or isn't what was asked for. That is no "I don't know". */
        UNREADABLE,
        /** The calling thread was interrupted: somebody no longer wants the answer. */
        CANCELLED
    }

    private final Kind kind;

    /** @param cause for debugging only: its text may name the Ollama URL, so don't log it or send it to a client */
    public ModelException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    public static ModelException unreadable() {
        return new ModelException(Kind.UNREADABLE, "no answer: the model's reply can't be read. Ask again", null);
    }

    public Kind kind() {
        return kind;
    }
}
