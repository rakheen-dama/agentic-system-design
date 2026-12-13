package com.agenticsystemdesign.agentsandharnesses.temporal;

import io.temporal.activity.Activity;
import io.temporal.activity.ActivityExecutionContext;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Runs an activity's work on its own thread and heartbeats every second until it returns.
 *
 * <p>Guarantee: a worker that dies is noticed at the activity's heartbeat timeout (not its start-to-close), and when
 * Temporal cancels the activity (a hard deadline, a cancelled run) or the worker shuts down, the work's thread is
 * interrupted rather than left running. The work must stop when interrupted (the model adapters and the sandbox do)
 * and must not call {@code Activity.getExecutionContext()}: it runs on another thread.
 */
public final class Heartbeat {

    /** The SDK throttles heartbeats to 0.8 x the heartbeat timeout; checking every second keeps cancellation prompt. */
    private static final long EVERY_MILLIS = 1_000;

    private Heartbeat() {
    }

    /**
     * @return what the work returned
     * @throws RuntimeException what the work threw, unchanged; or the SDK's cancellation once the activity is
     *                          cancelled
     */
    public static <T> T whileRunning(String name, Callable<T> work) {
        ActivityExecutionContext activity = Activity.getExecutionContext();
        var task = new FutureTask<>(work);
        Thread.ofVirtual().name(name).start(task);
        try {
            while (true) {
                try {
                    return task.get(EVERY_MILLIS, TimeUnit.MILLISECONDS);
                } catch (TimeoutException stillRunning) {
                    activity.heartbeat(null); // throws ActivityCanceledException once Temporal cancels the activity
                }
            }
        } catch (ExecutionException e) {
            if (e.getCause() instanceof Error error) {
                throw error;
            }
            throw e.getCause() instanceof RuntimeException failure ? failure : Activity.wrap(e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); // the worker is shutting down now
            throw Activity.wrap(e);
        } finally {
            task.cancel(true); // a no-op once the work returned; otherwise it interrupts it
        }
    }
}
