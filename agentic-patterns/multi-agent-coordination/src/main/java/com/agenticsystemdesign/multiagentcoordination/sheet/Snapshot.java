package com.agenticsystemdesign.multiagentcoordination.sheet;

import com.agenticsystemdesign.multiagentcoordination.mill.Part;
import java.util.Arrays;
import java.util.List;

/** The sheet at one moment: what an agent reads before it chooses. */
public record Snapshot(Letter letter, List<Booking> bookings) {

    public boolean has(Part part) {
        return bookings.stream().anyMatch(booking -> booking.part() == part);
    }

    /** The money that isn't spent yet. */
    public int left() {
        return letter.party().budget() - bookings.stream().mapToInt(Booking::price).sum();
    }

    public List<Part> open() {
        return Arrays.stream(Part.values()).filter(part -> !has(part)).toList();
    }
}
