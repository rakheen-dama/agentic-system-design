package com.agenticsystemdesign.routing.centre;

import com.agenticsystemdesign.routing.centre.Booking.Kind;
import com.agenticsystemdesign.routing.centre.Booking.Status;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * The leisure centre's own system, standing in for a booking database. It has one write, and that write checks for
 * itself whose booking it is and what kind: it doesn't rely on the route that called it.
 */
@Component
public final class CentreDesk {

    /** The fake world's date, so that "Thursday" always means the same day. */
    static final LocalDate TODAY = LocalDate.of(2027, 1, 4);

    private static final List<Booking> BOOKINGS = List.of(
            active("CL-207", "nadia", Kind.CLASS, "Lane swimming", LocalDateTime.of(2027, 1, 7, 18, 0)),
            active("CL-212", "nadia", Kind.CLASS, "Yoga", LocalDateTime.of(2027, 1, 9, 10, 0)),
            active("RM-118", "nadia", Kind.ROOM, "Studio 2", LocalDateTime.of(2027, 1, 7, 19, 30)),
            active("RM-121", "tom", Kind.ROOM, "Badminton court 1", LocalDateTime.of(2027, 1, 7, 17, 0)));

    private static final List<Payment> PAYMENTS = List.of(
            new Payment("nadia", LocalDate.of(2026, 12, 1), "membership", 30),
            new Payment("nadia", LocalDate.of(2026, 12, 3), "Studio 2 hire (RM-118)", 24),
            new Payment("nadia", LocalDate.of(2026, 12, 5), "late cancellation fee for a class", 6));

    /** What anybody may know, by topic. */
    static final Map<String, String> INFORMATION = Map.of(
            "hours", "Pool 07:00-21:00 on weekdays, 08:00-18:00 at weekends. Gym 06:00-22:00 every day.",
            "prices", "Day pass £9.",
            "rules", "Classes and rooms are free to cancel up to 24 hours before, and cost £6 after that.");

    private final Map<String, Booking> bookings = new LinkedHashMap<>();

    public CentreDesk() {
        reset();
    }

    /** Every booking of a member, cancelled ones included. */
    public synchronized List<Booking> bookings(String member) {
        return bookings.values().stream().filter(booking -> booking.member().equals(member)).toList();
    }

    /** A member's active bookings of one kind: all that a booking route may know. */
    public List<Booking> active(String member, Kind kind) {
        return bookings(member).stream()
                .filter(booking -> booking.kind() == kind && booking.status() == Status.ACTIVE).toList();
    }

    /**
     * Cancels an active booking of this member and this kind. Returns it, or nothing when there is no such booking, and
     * then nothing changes: not for another member's booking, not for another kind, not a second time.
     */
    public synchronized Optional<Booking> cancel(String member, Kind kind, String ref) {
        Optional<Booking> found = active(member, kind).stream().filter(b -> b.ref().equalsIgnoreCase(ref)).findFirst();
        found.ifPresent(b -> bookings.put(b.ref(),
                new Booking(b.ref(), b.member(), b.kind(), b.what(), b.when(), Status.CANCELLED)));
        return found;
    }

    public List<Payment> payments(String member, YearMonth month) {
        return PAYMENTS.stream()
                .filter(p -> p.member().equals(member) && YearMonth.from(p.date()).equals(month)).toList();
    }

    public synchronized void reset() {
        bookings.clear();
        BOOKINGS.forEach(booking -> bookings.put(booking.ref(), booking));
    }

    private static Booking active(String ref, String member, Kind kind, String what, LocalDateTime when) {
        return new Booking(ref, member, kind, what, when, Status.ACTIVE);
    }
}
