package com.agenticsystemdesign.multiagentcoordination.plan;

import com.agenticsystemdesign.multiagentcoordination.mill.Part;
import com.agenticsystemdesign.multiagentcoordination.sheet.Booking;
import java.util.List;

/**
 * "The games are over before supper starts", as the one reader found it in the letter.
 *
 * @param parts nothing, or two: the first is over before the second starts
 * @param words what it copied
 */
public record Order(List<Part> parts, String words) {

    public static final Order NONE = new Order(List.of(), "");

    /** Whether a booking can be added to these. */
    public boolean allows(List<Booking> plan, Booking next) {
        return parts.isEmpty() || plan.stream().noneMatch(other -> tooLate(next, other) || tooLate(other, next));
    }

    private boolean tooLate(Booking one, Booking other) {
        return one.part() == parts.getFirst() && other.part() == parts.getLast() && one.end() > other.start();
    }
}
