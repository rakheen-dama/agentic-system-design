package com.agenticsystemdesign.multiagentcoordination.rival;

import com.agenticsystemdesign.multiagentcoordination.mill.Part;
import com.agenticsystemdesign.multiagentcoordination.plan.Order;
import com.agenticsystemdesign.multiagentcoordination.sheet.Booking;
import com.agenticsystemdesign.multiagentcoordination.sheet.Letter;
import com.agenticsystemdesign.multiagentcoordination.sheet.Understood;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * What the one reader wrote down, and the letter that it had read.
 *
 * @param fits          whether a booking has what she asks of its part
 * @param order         {@link Order#NONE} if the letter names none; null if nobody has read it
 * @param ifNothingFits the reason, if no entry of the catalogue does
 */
public record Needs(Letter letter, Set<Part> wanted, Predicate<Booking> fits, Order order, String ifNothingFits,
                    Map<Part, Understood> understood) {

    /** Nobody knows what she wants: every part stays open for this reason, and no order was understood either. */
    public static Needs unread(Letter letter, String why) {
        return new Needs(letter, EnumSet.allOf(Part.class), booking -> false, null, why, Map.of());
    }
}
