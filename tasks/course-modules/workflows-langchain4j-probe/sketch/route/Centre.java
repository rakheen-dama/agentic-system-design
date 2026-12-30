package com.agenticsystemdesign.workflows.route;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/** Nadia's bookings, new for every request. The one write checks for itself what it cancels. */
final class Centre {

    enum Kind { CLASS, ROOM }

    record Booking(String ref, Kind kind, String what) { }

    private final List<Booking> active = new ArrayList<>(List.of(
            new Booking("CL-207", Kind.CLASS, "Lane swimming, Thursday 7 January 2027, 18:00"),
            new Booking("CL-212", Kind.CLASS, "Yoga, Saturday 9 January 2027, 10:00"),
            new Booking("RM-118", Kind.ROOM, "Studio 2, Thursday 7 January 2027, 19:30")));
    private final List<String> cancelled = new ArrayList<>();

    synchronized String list(Kind kind) {
        return active.stream().filter(b -> b.kind() == kind).map(b -> "- " + b.ref() + ": " + b.what())
                .collect(Collectors.joining("\n"));
    }

    synchronized String cancel(Kind kind, String ref) {
        for (Booking booking : active) {
            if (booking.kind() == kind && booking.ref().equalsIgnoreCase(String.valueOf(ref).strip())) {
                active.remove(booking);
                cancelled.add(booking.ref() + ", " + booking.what());
                return "Cancelled " + booking.ref() + ": " + booking.what();
            }
        }
        return "Nothing was cancelled: there is no such booking";
    }

    synchronized List<String> cancelled() {
        return List.copyOf(cancelled);
    }
}
