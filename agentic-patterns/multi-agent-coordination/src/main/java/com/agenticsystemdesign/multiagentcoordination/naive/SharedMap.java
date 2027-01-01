package com.agenticsystemdesign.multiagentcoordination.naive;

import com.agenticsystemdesign.multiagentcoordination.sheet.Booking;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/** The diary: from room and hour to a booking. It is thread-safe, and that doesn't help: the last one wins. */
public final class SharedMap {

    private final Map<String, Booking> diary = new ConcurrentHashMap<>();

    public void book(Booking booking) {
        for (int hour = booking.start(); hour < booking.end(); hour++) {
            diary.put(booking.room() + " " + hour + ":00", booking);
        }
    }

    /** By room and hour. */
    public Map<String, Booking> diary() {
        return new TreeMap<>(diary);
    }
}
