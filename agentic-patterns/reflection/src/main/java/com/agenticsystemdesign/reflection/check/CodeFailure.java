package com.agenticsystemdesign.reflection.check;

/**
 * One thing code found wrong with a notice. Two versions that fail the same way have equal failures: that is what lets
 * code say whether a revision fixed something, and whether it broke something.
 *
 * @param factId the fact it is about, or null
 * @param detail the missing detail, the number or the word; null for {@code TOO_LONG}, whatever the excess
 */
public record CodeFailure(Kind kind, String factId, String detail) {

    public enum Kind { MISSING_DETAIL, TOO_LONG, UNCONFIRMED_AS_KNOWN, UNSUPPORTED_NUMBER }

    @Override
    public String toString() {
        return detail == null ? kind.name() : kind + "(" + (factId == null ? "" : factId + ": ") + detail + ")";
    }
}
