package com.agenticsystemdesign.multiagentcoordination.sheet;

import com.agenticsystemdesign.multiagentcoordination.mill.Entry;
import com.agenticsystemdesign.multiagentcoordination.mill.Part;
import com.agenticsystemdesign.multiagentcoordination.mill.Party;
import com.agenticsystemdesign.multiagentcoordination.mill.Place;
import com.agenticsystemdesign.multiagentcoordination.mill.Room;
import java.util.ArrayList;
import java.util.List;

/**
 * A choice, and the letter that had been read when it was made. {@link Sheet#write} takes nothing else, so nobody can hand
 * an old choice in for a new letter.
 *
 * @param start the full hour at which it starts
 */
public record Booking(Letter letter, Entry entry, Room room, int start, Understood understood) {

    public Part part() {
        return entry.part();
    }

    public int end() {
        return start + entry.hours();
    }

    public int price() {
        return entry.price(letter.party());
    }

    /** One room, and the hours overlap. To start when the other ends is fine. */
    public boolean clashesWith(Booking other) {
        return room == other.room && start < other.end() && other.start < end();
    }

    /** What is wrong with it all by itself: hours, guests, sockets, the weather. */
    public List<String> whatThePlaceForbids() {
        Party party = letter.party();
        List<String> no = new ArrayList<>();
        if (start < party.opens() || start >= party.ends() || end() > party.ends()) {
            no.add("%s would run from %d:00 to %d:00, and the party is from %d:00 to %d:00"
                    .formatted(entry.name(), start, end(), party.opens(), party.ends()));
        }
        if (end() > room.closes()) {
            no.add("%s closes at %d:00, and %s would end at %d:00"
                    .formatted(room, room.closes(), entry.name(), end()));
        }
        if (party.guests() > room.guests()) {
            no.add("%s holds %d guests, and %d are coming".formatted(room, room.guests(), party.guests()));
        }
        if (entry.socket() && !room.sockets()) {
            no.add("%s needs a socket, and %s has none".formatted(entry.name(), room));
        }
        if (entry.place() != Place.ANYWHERE && (entry.place() == Place.INDOORS) != room.indoors()) {
            no.add("%s can't be in %s".formatted(entry.name(), room));
        }
        return no;
    }

    @Override
    public String toString() {
        return "%s (%s), %d:00 to %d:00".formatted(entry.name(), part(), start, end());
    }
}
