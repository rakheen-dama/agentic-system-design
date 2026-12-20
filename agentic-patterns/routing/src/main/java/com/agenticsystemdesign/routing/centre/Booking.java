package com.agenticsystemdesign.routing.centre;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** A member's place in a class, or a room they hired. */
public record Booking(String ref, String member, Kind kind, String what, LocalDateTime when, Status status) {

    public enum Kind { CLASS, ROOM }

    public enum Status { ACTIVE, CANCELLED }

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("EEEE d MMMM uuuu, HH:mm", Locale.UK);

    /** Weekday and date together: a 4B model gets weekdays wrong when it has to work them out. */
    public String describe() {
        return "%s: %s, %s".formatted(ref, what, WHEN.format(when));
    }
}
