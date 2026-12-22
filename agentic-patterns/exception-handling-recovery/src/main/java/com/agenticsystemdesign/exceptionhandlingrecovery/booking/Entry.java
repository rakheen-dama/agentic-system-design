package com.agenticsystemdesign.exceptionhandlingrecovery.booking;

/**
 * One request to a supplier, as the ledger has it. It exists before the request is sent, so it can be undone whatever
 * becomes of the request.
 *
 * @param key  travels with the booking, with every further try of it, and with its cancellation
 * @param text the supplier's words, or what we know instead
 */
public record Entry(String key, Need need, String supplier, State state, String reference, String text) {

    public enum State {
        /** Sent, perhaps. Until we hear more, it may be booked. */
        REQUESTED,
        BOOKED,
        /** The supplier said no. There is nothing to undo. */
        REFUSED,
        CANCELLED,
        NOTHING_THERE,
        /** It is booked, or may be, and we couldn't undo it. */
        NEEDS_A_PERSON
    }
}
