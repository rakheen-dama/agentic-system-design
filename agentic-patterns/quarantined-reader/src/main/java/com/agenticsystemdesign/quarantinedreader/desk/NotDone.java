package com.agenticsystemdesign.quarantinedreader.desk;

/** Orla asked for something that can't be done. Nothing has changed. */
public class NotDone extends RuntimeException {

    /** There is no such thing; it isn't what the card asks; the card is used, or the book has changed since. */
    public enum Kind { UNKNOWN, NOT_AN_ANSWER, TOO_LATE }

    public final Kind kind;

    public static NotDone unknown(String what) {
        return new NotDone(Kind.UNKNOWN, "there is no " + what);
    }

    NotDone(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }
}
