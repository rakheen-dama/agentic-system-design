package com.agenticsystemdesign.exceptionhandlingrecovery.booking;

import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Entry.State;
import java.util.ArrayList;
import java.util.List;

/**
 * Everything a plan has asked of anybody, written down <em>before</em> it is asked. That order is the module's point:
 * <ul>
 *   <li>a request whose answer never came is in here, and is undone like a booking;</li>
 *   <li>what is left to undo is worked out from the entries' states. There is no second list that an entry could be
 *       missing from;</li>
 *   <li>the closing report is read off the same entries.</li>
 * </ul>
 * No clock, no I/O, no framework: it lives in the workflow's state, and Temporal rebuilds it after a crash.
 */
public final class UndoLedger {

    public static final String NO_ANSWER = "no answer to the cancellation";

    private final String planId;
    private final List<Entry> entries = new ArrayList<>();

    public UndoLedger(String planId) {
        this.planId = planId;
    }

    /**
     * Call this first, then the supplier, with the entry this returns. Its key is the entry's place in the ledger, so a
     * replay after a crash arrives at the same one.
     *
     * @throws IllegalStateException if the need is booked already: there is never a second coach
     */
    public Entry register(Need need, String supplier) {
        if (met(need)) {
            throw new IllegalStateException("the " + need.label() + " is booked already");
        }
        Entry entry = new Entry(planId + "-" + (entries.size() + 1), need, supplier, State.REQUESTED, "", "");
        entries.add(entry);
        return entry;
    }

    /** The answer to a booking. Anything but a clear yes or no settles nothing: the entry stays open. */
    public void answered(String key, Answer answer) {
        switch (answer.fate()) {
            case BOOKED -> record(key, State.BOOKED, answer);
            case REFUSED -> record(key, State.REFUSED, answer);
            case CANCELLED, NOTHING_THERE -> { }
        }
    }

    /** The answer to a cancellation. */
    public void undone(String key, Answer answer) {
        record(key, switch (answer.fate()) {
            case CANCELLED -> State.CANCELLED;
            case NOTHING_THERE -> State.NOTHING_THERE;
            case BOOKED, REFUSED -> State.NEEDS_A_PERSON; // it won't cancel
        }, answer);
    }

    /** The cancellation was never answered. What we had on record about the entry stays. */
    public void stuck(String key) {
        record(key, State.NEEDS_A_PERSON, new Answer(null, "", NO_ANSWER));
    }

    public boolean met(Need need) {
        return entries.stream().anyMatch(entry -> entry.need() == need && entry.state() == State.BOOKED);
    }

    /**
     * What has to be undone, last first.
     *
     * @param keepBookings true only for a plan that has everything. Its unanswered requests are undone all the same:
     *                     the silent coach firm may have booked a coach too
     */
    public List<Entry> toUndo(boolean keepBookings) {
        return entries.reversed().stream()
                .filter(entry -> entry.state() == State.REQUESTED || entry.state() == State.BOOKED && !keepBookings)
                .toList();
    }

    public List<Entry> entries() {
        return List.copyOf(entries);
    }

    private void record(String key, State state, Answer answer) {
        entries.replaceAll(entry -> !entry.key().equals(key) ? entry : new Entry(key, entry.need(), entry.supplier(),
                state, answer.reference().isEmpty() ? entry.reference() : answer.reference(), answer.text()));
    }
}
