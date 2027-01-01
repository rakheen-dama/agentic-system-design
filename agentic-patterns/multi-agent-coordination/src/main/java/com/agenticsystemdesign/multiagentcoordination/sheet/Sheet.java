package com.agenticsystemdesign.multiagentcoordination.sheet;

import com.agenticsystemdesign.multiagentcoordination.mill.Part;
import com.agenticsystemdesign.multiagentcoordination.mill.Party;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * One party's plan. Whoever books, books here: an agent, the one reader, a person at the counter. Its lock is
 * held for a few comparisons and never while a model thinks. In memory: a restart loses the plan.
 */
public class Sheet {

    static final int LETTERS = 5;

    private final Rules rules;
    private final Map<Part, Booking> bookings = new LinkedHashMap<>(); // in the order in which they were made
    private Letter letter;
    private boolean closed;

    public Sheet(Rules rules, String text, Party party) {
        this.rules = rules;
        this.letter = new Letter(1, text, party);
    }

    public synchronized Snapshot read() {
        return new Snapshot(letter, List.copyOf(bookings.values()));
    }

    /** Books all of them and answers with nothing, or books none and says why not. */
    public synchronized List<String> write(Booking... together) {
        if (closed && together.length > 0) {
            return List.of("the plan is closed");
        }
        var standing = new ArrayList<>(bookings.values());
        for (Booking booking : together) {
            if (booking.letter() != letter) {
                return List.of(booking + ": she has written again since her letter was read");
            }
            List<String> reasons = rules.against(booking, standing, letter.party());
            if (!reasons.isEmpty()) {
                return reasons;
            }
            standing.add(booking);
        }
        standing.forEach(booking -> bookings.put(booking.part(), booking));
        return List.of();
    }

    /**
     * What was chosen for the old letter goes: code can't tell what her new words change. The form is changed
     * here, under the lock, since two letters may come together.
     *
     * @throws IllegalStateException    the plan is closed, or she has written five letters
     * @throws IllegalArgumentException there can be no such party; nothing has changed then
     */
    public synchronized void customerWrites(String text, UnaryOperator<Party> changes) {
        if (closed) {
            throw new IllegalStateException("the plan is closed: start a new one");
        }
        if (letter.version() == LETTERS) {
            throw new IllegalStateException("that would be letter 6, and a plan takes " + LETTERS);
        }
        letter = letter.followedBy(text, changes.apply(letter.party()));
        bookings.clear();
    }

    /** The end, unless she has written since this letter was read. */
    public synchronized boolean close(Letter planned) {
        if (planned == letter) {
            closed = true;
        }
        return planned == letter;
    }

    /** The end, whatever happened. */
    public synchronized Snapshot end() {
        closed = true;
        return read();
    }
}
