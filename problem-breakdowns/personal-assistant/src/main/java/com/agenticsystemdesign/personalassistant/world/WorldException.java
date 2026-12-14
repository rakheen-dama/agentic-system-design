package com.agenticsystemdesign.personalassistant.world;

/** A provider refused or failed a call. */
public class WorldException extends RuntimeException {

    public enum Kind {
        /** A missing or unknown credential (HTTP 401). */
        UNAUTHORIZED,
        /** The request is wrong (no such slot, a person who doesn't share their calendar). */
        BAD_REQUEST,
        /**
         * The operation was done and committed, but its response was lost (a timeout): the caller can't tell whether
         * it happened. Injected by {@link WorldFaults#loseResponseAfterCommit}.
         */
        LOST_RESPONSE,
        /** The provider is down (HTTP 503). */
        UNAVAILABLE
    }

    private final Kind kind;

    public WorldException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }
}
