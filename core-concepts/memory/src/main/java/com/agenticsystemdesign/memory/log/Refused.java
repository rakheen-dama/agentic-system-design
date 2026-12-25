package com.agenticsystemdesign.memory.log;

/** Somebody asked for what can't be done. The reason is for them, and quotes no customer. Nothing has changed. */
public class Refused extends RuntimeException {

    public enum Kind {
        /** The request itself is wrong. */
        BAD_REQUEST,
        NOT_FOUND,
        /** It was fine once: something has changed, or has to change first. */
        CONFLICT
    }

    private final Kind kind;

    public Refused(Kind kind, String why) {
        super(why);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }

    public static Refused badRequest(String why) {
        return new Refused(Kind.BAD_REQUEST, why);
    }

    public static Refused conflict(String why) {
        return new Refused(Kind.CONFLICT, why);
    }

    public static Refused notFound(String why) {
        return new Refused(Kind.NOT_FOUND, why);
    }
}
