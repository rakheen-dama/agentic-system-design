package com.agenticsystemdesign.multiagentcoordination.team;

import com.agenticsystemdesign.multiagentcoordination.sheet.Booking;
import com.agenticsystemdesign.multiagentcoordination.sheet.Understood;

/**
 * What an agent came back with: a booking, and what its part needs at least; or none, and why. An agent knows one look, so its
 * reason speaks of nothing else; what was found out at earlier looks, {@link #after} puts together.
 *
 * @param atLeast    the price of the cheapest entry that has what the agent wrote down
 * @param waits      its turn isn't over, or only money that is kept for others stood in the way
 * @param understood what it wrote down, or null
 */
public record Answer(boolean wanted, Booking booking, int atLeast, String reason, boolean waits, Understood understood) {

    static final Answer NOT_ASKED = new Answer(true, null, 0, "not asked yet", true, null);

    public static Answer chosen(Booking booking, int atLeast) {
        return new Answer(true, booking, atLeast, "not handed in yet", true, booking.understood());
    }

    public static Answer notWanted(Understood understood) {
        return new Answer(false, null, 0, "not wanted", false, understood);
    }

    public static Answer none(String reason) {
        return none(reason, null);
    }

    public static Answer none(String reason, Understood understood) {
        return new Answer(true, null, 0, reason, false, understood);
    }

    /** The choice is off, for this reason. What was understood stays. */
    Answer off(String reason) {
        return none(reason, understood);
    }

    /**
     * As the answer to a later look. The part was wanted a moment ago, so "not wanted" doesn't count any more; and what was
     * understood then isn't lost if this look understood nothing.
     */
    Answer after(Answer before) {
        if (!wanted) {
            return before.off("asked again, its agent said that it isn't wanted");
        }
        return understood != null ? this : new Answer(true, booking, atLeast, reason, waits, before.understood);
    }

    Answer waiting() {
        return new Answer(wanted, booking, atLeast, reason, true, understood);
    }
}
