package com.agenticsystemdesign.exceptionhandlingrecovery.booking;

/**
 * What a supplier said about one key. A no is an answer too, and is never asked for again; only silence is an
 * exception.
 *
 * @param reference the supplier's own reference, if it ever booked
 * @param text      the supplier's words
 */
public record Answer(Fate fate, String reference, String text) {

    public enum Fate {
        BOOKED, REFUSED, CANCELLED,
        /** Cancelled, and there was no booking under this key. There will never be one. */
        NOTHING_THERE
    }
}
