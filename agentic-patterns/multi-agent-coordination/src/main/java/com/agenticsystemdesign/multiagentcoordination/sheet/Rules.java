package com.agenticsystemdesign.multiagentcoordination.sheet;

import com.agenticsystemdesign.multiagentcoordination.mill.Mill;
import com.agenticsystemdesign.multiagentcoordination.mill.Party;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** What has to hold between the bookings of one party. Pure code, and it looks at what stands there now. */
public final class Rules {

    private final Mill mill;

    public Rules(Mill mill) {
        this.mill = mill;
    }

    /** Every reason why it can't stand, looked at against everything that stands there now. */
    public List<String> against(Booking booking, Collection<Booking> standing, Party party) {
        if (!mill.has(booking.entry())) {
            return List.of("that isn't in the catalogue");
        }
        var no = new ArrayList<String>();
        int left = party.budget();
        for (Booking other : standing) {
            if (other.part() == booking.part()) {
                no.add("%s is booked already: %s".formatted(booking.part(), other));
            } else if (booking.clashesWith(other)) {        // one room, and the hours overlap
                no.add("%s is taken: %s".formatted(booking.room(), other));
            }
            left -= other.price();
        }
        if (booking.price() > left) {
            no.add("it costs £%d, and £%d is left".formatted(booking.price(), left));
        }
        no.addAll(booking.whatThePlaceForbids());           // hours, guests, sockets, indoors
        return no;
    }
}
