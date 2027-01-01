package com.agenticsystemdesign.multiagentcoordination.plan;

import com.agenticsystemdesign.multiagentcoordination.mill.Part;
import com.agenticsystemdesign.multiagentcoordination.sheet.Booking;
import com.agenticsystemdesign.multiagentcoordination.sheet.Letter;
import com.agenticsystemdesign.multiagentcoordination.sheet.Snapshot;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * How a plan ended.
 *
 * @param bookings what somebody was told is booked
 * @param missing  every other part, and why
 * @param order    what the one reader understood about the order of the parts; null if nobody was asked, or nobody answered
 * @param diary    for the versions on the map: who really has each room and hour
 */
public record Plan(Letter letter, List<Booking> bookings, Map<Part, Missing> missing, Order order,
                   Map<String, Booking> diary) {

    /** For each part a booking or a reason. A booking comes first: somebody else may have made it meanwhile. */
    public static Plan of(Snapshot end, Function<Part, Missing> why) {
        Map<Part, Missing> missing = new EnumMap<>(Part.class);
        end.open().forEach(part -> missing.put(part, why.apply(part)));
        return new Plan(end.letter(), end.bookings(), missing, null, Map.of());
    }

    public Plan inOrder(Order understood) {
        return new Plan(letter, bookings, missing, understood, diary);
    }

    public Plan onTheMap(Map<String, Booking> diary) {
        return new Plan(letter, bookings, missing, order, diary);
    }
}
