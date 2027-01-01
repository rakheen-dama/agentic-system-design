package com.agenticsystemdesign.multiagentcoordination.rival;

import com.agenticsystemdesign.multiagentcoordination.mill.Mill;
import com.agenticsystemdesign.multiagentcoordination.mill.Part;
import com.agenticsystemdesign.multiagentcoordination.mill.Room;
import com.agenticsystemdesign.multiagentcoordination.plan.Missing;
import com.agenticsystemdesign.multiagentcoordination.sheet.Booking;
import com.agenticsystemdesign.multiagentcoordination.sheet.Rules;
import com.agenticsystemdesign.multiagentcoordination.sheet.Understood;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/** Looks for a plan, part by part, with a step back when a part finds no place. No model. */
public final class PlanSearch {

    public record Found(Booking[] bookings, Map<Part, Missing> missing) { }

    private final Mill mill;
    private final Rules rules;

    public PlanSearch(Mill mill) {
        this.mill = mill;
        this.rules = new Rules(mill);
    }

    /**
     * Plans around what stands already. A part that nothing suits is left open, and the others are planned.
     * If those can't be had together, none of them is.
     */
    public Found around(List<Booking> standing, Needs needs) {
        Map<Part, List<Booking>> options = new EnumMap<>(Part.class);
        Map<Part, Missing> missing = new EnumMap<>(Part.class);
        for (Part part : Part.values()) {
            if (standing.stream().anyMatch(booking -> booking.part() == part)) {
                continue; // somebody has booked it
            }
            Understood understood = needs.understood().get(part);
            List<Booking> has = everywhere(part, needs, understood).filter(needs.fits()).toList();
            List<Booking> suits = has.stream().filter(booking ->
                    rules.against(booking, standing, needs.letter().party()).isEmpty()).toList();
            if (!needs.wanted().contains(part)) {
                missing.put(part, new Missing(false, "not wanted", understood));
            } else if (suits.isEmpty()) {
                String why = has.isEmpty() ? needs.ifNothingFits() : noPlace(needs);
                missing.put(part, new Missing(true, why, understood));
            } else {
                options.put(part, suits);
            }
        }
        List<Booking> plan = new ArrayList<>(standing);
        if (!extend(plan, List.copyOf(options.values()), needs)) {
            options.keySet().forEach(part -> missing.put(part, new Missing(true,
                    "each part can be had, but not all of them together", needs.understood().get(part))));
        }
        return new Found(plan.subList(standing.size(), plan.size()).toArray(Booking[]::new), missing);
    }

    private static String noPlace(Needs needs) {
        int guests = needs.letter().party().guests();
        return Room.canHold(guests) ? "what suits is too dear, or there is no room and hour for it"
                : "no room holds %d guests".formatted(guests);
    }

    private boolean extend(List<Booking> plan, List<List<Booking>> open, Needs needs) {
        if (open.isEmpty()) {
            return true;
        }
        for (Booking next : open.getFirst()) {
            if (!needs.order().allows(plan, next)
                    || !rules.against(next, plan, needs.letter().party()).isEmpty()) {
                continue;
            }
            plan.add(next);
            if (extend(plan, open.subList(1, open.size()), needs)) {
                return true;
            }
            plan.removeLast(); // a step back
        }
        return false;
    }

    /** Every entry in every room at every hour. */
    private Stream<Booking> everywhere(Part part, Needs needs, Understood understood) {
        return mill.entries(part).stream().flatMap(entry -> Arrays.stream(Room.values()).flatMap(room ->
                IntStream.range(needs.letter().party().opens(), needs.letter().party().ends())
                        .mapToObj(hour -> new Booking(needs.letter(), entry, room, hour, understood))));
    }
}
