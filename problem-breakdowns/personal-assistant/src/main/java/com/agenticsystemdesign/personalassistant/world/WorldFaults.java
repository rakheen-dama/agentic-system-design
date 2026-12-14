package com.agenticsystemdesign.personalassistant.world;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

/**
 * Faults the demo and the tests switch on, all off by default. They make the lesson's failures happen on demand:
 * an action that went through but whose response never came back, a read-back that can't answer.
 */
@Component
public class WorldFaults {

    /** A provider operation that changes something. */
    public enum Op { CREATE_EVENT, SEND_MAIL, BOOK }

    private final Map<Op, AtomicInteger> loseResponses = new ConcurrentHashMap<>();
    private volatile boolean bookingsPageDown;
    private volatile boolean sentFolderLag;

    /** The next {@code n} calls of {@code op} do the work, commit, and then lose their response (a timeout). */
    public void loseResponseAfterCommit(Op op, int n) {
        loseResponses.computeIfAbsent(op, o -> new AtomicInteger()).set(n);
    }

    /** Sites answer 503 for "my bookings": a booking can't be read back. */
    public void bookingsPageDown(boolean down) {
        bookingsPageDown = down;
    }

    /** The mail API's sent-folder search doesn't show new messages yet (search is eventually consistent). */
    public void sentFolderLag(boolean lag) {
        sentFolderLag = lag;
    }

    public void reset() {
        loseResponses.clear();
        bookingsPageDown = false;
        sentFolderLag = false;
    }

    boolean takeLostResponse(Op op) {
        AtomicInteger left = loseResponses.get(op);
        return left != null && left.getAndUpdate(n -> Math.max(0, n - 1)) > 0;
    }

    boolean bookingsPageDown() {
        return bookingsPageDown;
    }

    boolean sentFolderLag() {
        return sentFolderLag;
    }
}
