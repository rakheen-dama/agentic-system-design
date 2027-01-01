package com.agenticsystemdesign.multiagentcoordination;

import static com.agenticsystemdesign.multiagentcoordination.mill.Part.SUPPER;

import com.agenticsystemdesign.multiagentcoordination.mill.Entry;
import com.agenticsystemdesign.multiagentcoordination.mill.Mill;
import com.agenticsystemdesign.multiagentcoordination.mill.Part;
import com.agenticsystemdesign.multiagentcoordination.mill.Party;
import com.agenticsystemdesign.multiagentcoordination.mill.Place;
import com.agenticsystemdesign.multiagentcoordination.mill.Room;
import com.agenticsystemdesign.multiagentcoordination.sheet.Booking;
import com.agenticsystemdesign.multiagentcoordination.sheet.Letter;
import com.agenticsystemdesign.multiagentcoordination.sheet.Understood;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * A random mill, and somebody who knows what is right without asking our rules: goes through every room a quarter of an hour
 * at a time, and adds the bill up from a price list of its own.
 */
public final class Judge {

    /** The judge's own copy of an entry. */
    private record Row(int fee, int perGuest, int hours, boolean socket, Place place) { }

    public final Mill mill;
    private final Map<String, Row> rows = new HashMap<>();

    private Judge(Random random, int each) {
        List<Entry> entries = new ArrayList<>();
        for (Part part : Part.values()) {
            for (int i = 0; i < each; i++) {
                Row row = new Row(random.nextInt(12) * 50, part == SUPPER ? 5 + random.nextInt(20) : 0,
                        1 + random.nextInt(2), random.nextInt(3) == 0, Place.values()[random.nextInt(3)]);
                String id = part.name().charAt(0) + "" + i;
                rows.put(id, row);
                entries.add(new Entry(id, part, id, row.fee, row.perGuest, row.hours, row.socket, row.place, null, ""));
            }
        }
        mill = new Mill(entries);
    }

    public static Judge randomWorld(Random random, int each) {
        return new Judge(random, each);
    }

    public int bill(Collection<Booking> all, Party party) {
        int sum = 0;
        for (Booking booking : all) {
            Row row = rows.get(booking.entry().id());
            sum += row.fee + row.perGuest * party.guests();
        }
        return sum;
    }

    /** What is wrong with these bookings, in plain words. */
    public Set<String> looksWrong(Collection<Booking> all, Party party) {
        Set<String> wrong = new TreeSet<>();
        for (Room room : Room.values()) {
            for (int quarter = 0; quarter < 30 * 4; quarter++) {
                int things = 0;
                for (Booking booking : all) {
                    Row row = rows.get(booking.entry().id());
                    if (booking.room() != room || quarter < booking.start() * 4
                            || quarter >= (booking.start() + row.hours) * 4) {
                        continue;
                    }
                    things++;
                    boolean yard = room == Room.YARD;
                    if (quarter < party.opens() * 4 || quarter >= party.ends() * 4 || quarter >= (yard ? 21 : 23) * 4) {
                        wrong.add("something at an hour when it can't be");
                    }
                    if (party.guests() > (room == Room.LOFT ? 45 : yard ? 150 : 120) || row.socket && yard
                            || row.place == Place.INDOORS && yard || row.place == Place.OPEN_AIR && !yard) {
                        wrong.add("something in a room where it can't be");
                    }
                }
                if (things > 1) {
                    wrong.add("two things in one room");
                }
            }
        }
        if (bill(all, party) > party.budget()) {
            wrong.add("she pays more than she has");
        }
        if (all.stream().map(booking -> booking.entry().part()).distinct().count() < all.size()) {
            wrong.add("one part twice");
        }
        return wrong;
    }

    public boolean fitsBeside(Collection<Booking> have, Booking more, Party party) {
        List<Booking> all = new ArrayList<>(have);
        all.add(more);
        return looksWrong(all, party).isEmpty();
    }

    /** Every booking of a part that could stand if it were the only one. */
    public Stream<Booking> every(Part part, Letter letter) {
        Party party = letter.party();
        return mill.entries(part).stream().flatMap(entry -> Arrays.stream(Room.values()).flatMap(room ->
                        IntStream.range(party.opens(), party.ends()).mapToObj(hour ->
                                new Booking(letter, entry, room, hour, Understood.BY_HAND))))
                .filter(booking -> looksWrong(List.of(booking), party).isEmpty());
    }

    public boolean inOrder(Collection<Booking> all, List<Part> order) {
        return order.isEmpty() || all.stream().noneMatch(one -> all.stream().anyMatch(other ->
                one.entry().part() == order.getFirst() && other.entry().part() == order.getLast()
                        && one.start() + rows.get(one.entry().id()).hours > other.start()));
    }

    /** Tries every combination. */
    public boolean exists(List<Booking> have, List<Part> left, Letter letter, Predicate<Booking> fits, List<Part> order) {
        if (left.isEmpty()) {
            return true;
        }
        for (Booking next : every(left.getFirst(), letter).filter(fits).toList()) {
            List<Booking> with = new ArrayList<>(have);
            with.add(next);
            if (looksWrong(with, letter.party()).isEmpty() && inOrder(with, order)
                    && exists(with, left.subList(1, left.size()), letter, fits, order)) {
                return true;
            }
        }
        return false;
    }
}
