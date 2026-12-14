package com.agenticsystemdesign.incidentinvestigationagent.temporal;

import io.temporal.activity.Activity;
import java.util.function.Supplier;

/**
 * Heartbeats every 5 s while slow work (a model call, a tool) runs inside an activity: a live slow call keeps its
 * activity alive, a dead worker stops beating and Temporal retries on another within the heartbeat timeout, not
 * after the start-to-close. A cancelled activity (the hard limit) learns it at the next beat, and the work's thread
 * is interrupted. (From personal-assistant, plus the interrupt.)
 */
public final class Heartbeats {

    private Heartbeats() { }

    public static <T> T beating(Supplier<T> work) {
        var context = Activity.getExecutionContext();
        Thread worker = Thread.currentThread();
        Object lock = new Object();
        boolean[] done = {false};
        Thread ticker = Thread.ofVirtual().start(() -> {
            try {
                while (!Thread.currentThread().isInterrupted()) {
                    context.heartbeat(null);
                    Thread.sleep(5_000);
                }
            } catch (InterruptedException stop) {
                // the work ended: stop beating
            } catch (RuntimeException cancelled) {
                synchronized (lock) {
                    if (!done[0]) {
                        worker.interrupt(); // cancelled (or the server lost the activity): stop the work too
                    }
                }
            }
        });
        try {
            return work.get();
        } finally {
            synchronized (lock) {
                done[0] = true;
            }
            ticker.interrupt();
        }
    }
}
