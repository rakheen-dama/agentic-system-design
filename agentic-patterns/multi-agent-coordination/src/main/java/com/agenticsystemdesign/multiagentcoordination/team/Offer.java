package com.agenticsystemdesign.multiagentcoordination.team;

import com.agenticsystemdesign.multiagentcoordination.mill.Entry;
import com.agenticsystemdesign.multiagentcoordination.mill.Mill;
import com.agenticsystemdesign.multiagentcoordination.mill.Part;
import com.agenticsystemdesign.multiagentcoordination.mill.Party;
import com.agenticsystemdesign.multiagentcoordination.mill.Room;
import com.agenticsystemdesign.multiagentcoordination.needs.PartNeeds;
import com.agenticsystemdesign.multiagentcoordination.sheet.Booking;
import com.agenticsystemdesign.multiagentcoordination.sheet.Snapshot;
import com.agenticsystemdesign.multiagentcoordination.sheet.Understood;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** What can still be booked for one part, by one reading of the sheet: the free hours, and what the money left pays for. */
record Offer(Part part, Snapshot read, int money, List<Slot> slots, List<Entry> entries) {

    /** A room and an hour, as a model reads and writes it. */
    record Slot(Room room, int hour) {
        @Override
        public String toString() {
            return room + " " + hour + ":00";
        }
    }

    /** @param kept the money that others need, which isn't offered */
    static Offer of(Mill mill, Part part, Snapshot read, int kept) {
        Party party = read.letter().party();
        Set<Slot> taken = new HashSet<>();
        read.bookings().forEach(booking -> IntStream.range(booking.start(), booking.end())
                .forEach(hour -> taken.add(new Slot(booking.room(), hour))));
        List<Slot> slots = Arrays.stream(Room.values()).filter(room -> room.guests() >= party.guests())
                .flatMap(room -> IntStream.range(party.opens(), Math.min(party.ends(), room.closes()))
                        .mapToObj(hour -> new Slot(room, hour)))
                .filter(slot -> !taken.contains(slot)).toList();
        int money = read.left() - kept;
        Offer everything = new Offer(part, read, money, slots, mill.entries(part));
        return new Offer(part, read, money, slots, everything.entries.stream()
                .filter(entry -> entry.price(party) <= money && !everything.starts(entry).isEmpty()).toList());
    }

    /** Why there is nothing to offer. */
    String whyEmpty() {
        int guests = read.letter().party().guests();
        return Room.canHold(guests) ? "nothing left to book for £%d".formatted(money)
                : "no room holds %d guests".formatted(guests);
    }

    /** Where and when it can start: the room can take it, and is free for its whole length. */
    List<Slot> starts(Entry entry) {
        return slots.stream().filter(slot -> booking(entry, slot, null).whatThePlaceForbids().isEmpty()
                && IntStream.range(0, entry.hours())
                .allMatch(later -> slots.contains(new Slot(slot.room(), slot.hour() + later)))).toList();
    }

    /** The only place where a choice of an agent's becomes a booking: it carries the letter that was in the request. */
    Booking booking(Entry entry, Slot slot, Understood understood) {
        return new Booking(read.letter(), entry, slot.room(), slot.hour(), understood);
    }

    /** What is wrong with a choice by itself: against the room, and against the needs that were written down with it. */
    List<String> whatIsWrong(Booking booking, PartNeeds needs) {
        List<String> wrong = new ArrayList<>(booking.whatThePlaceForbids());
        wrong.addAll(needs.missing(booking));
        if (wrong.isEmpty() && !starts(booking.entry()).contains(new Slot(booking.room(), booking.start()))) {
            wrong.add("%s isn't free for %d hours from %d:00".formatted(booking.room(), booking.entry().hours(),
                    booking.start()));
        }
        return wrong;
    }

    /** What has all of these needs somewhere. Code looks, so that no model has to say "none". */
    List<Entry> matching(PartNeeds needs) {
        return entries.stream().filter(entry -> starts(entry).stream()
                .anyMatch(slot -> needs.missing(booking(entry, slot, null)).isEmpty())).toList();
    }

    /** {@code MILL_FLOOR at 17:00 or 18:00, YARD at 17:00}. */
    String times(Entry entry) {
        List<Slot> starts = starts(entry);
        return starts.stream().map(Slot::room).distinct().map(room -> room + " at " + starts.stream()
                .filter(slot -> slot.room() == room).map(slot -> slot.hour() + ":00")
                .collect(Collectors.joining(" or "))).collect(Collectors.joining(", "));
    }
}
