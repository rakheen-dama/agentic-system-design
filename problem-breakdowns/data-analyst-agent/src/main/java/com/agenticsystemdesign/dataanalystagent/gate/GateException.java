package com.agenticsystemdesign.dataanalystagent.gate;

/** A statement gave no result. The kind says why. */
public class GateException extends RuntimeException {

    public enum Kind {
        /** Postgres refused it: the message is Postgres's own. */
        REFUSED,
        TOO_SLOW,
        TOO_BIG,
        /** This login has no connection free. */
        BUSY,
        /** The database can't be reached. */
        AWAY
    }

    private static final int LONGEST = 300; // Postgres quotes what it refuses, even if that is megabytes long

    private final Kind kind;

    public GateException(Kind kind, String message) {
        super(message.length() > LONGEST ? message.substring(0, LONGEST) : message);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }
}
