package com.agenticsystemdesign.agentsandharnesses.run;

import com.agenticsystemdesign.agentsandharnesses.contracts.Limits;
import io.temporal.workflow.CancellationScope;
import io.temporal.workflow.TimerOptions;
import io.temporal.workflow.Workflow;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * A run's active time and the two deadlines on it. Waiting for a maintainer is not active time, so it uses up
 * neither deadline: the deadline timers exist only while a segment of work runs, and each segment arms them for
 * what is left. The soft one raises a flag (the loop asks the model to wrap up); the hard one cancels the segment's
 * scope with whatever is in flight in it: a model call, tools, a subagent. Workflow code: workflow time and durable
 * timers only, so a replay arrives at the same decisions.
 */
final class ActiveClock {

    private final long softMillis;
    private final long hardMillis;
    private final CancellationScope root;
    private long usedMillis;
    private long segmentStart = -1;
    private boolean softPassed;
    private boolean hardPassed;

    /** @param root the workflow's own scope: its cancellation is a cancelled run, not a deadline */
    ActiveClock(Limits limits, CancellationScope root) {
        this.softMillis = limits.softDeadlineSeconds() * 1000L;
        this.hardMillis = limits.hardDeadlineSeconds() * 1000L;
        this.root = root;
    }

    /**
     * Runs {@code body} as active time, in a scope the hard deadline cancels.
     *
     * @return the body's result, or empty if the hard deadline cut it short (or had already passed)
     */
    <T> Optional<T> runActive(Supplier<T> body) {
        if (hardPassed || usedMillis >= hardMillis) {
            hardPassed = true;
            return Optional.empty();
        }
        List<T> result = new ArrayList<>(1);
        CancellationScope work = Workflow.newCancellationScope(() -> result.add(body.get()));
        CancellationScope timers = start(work);
        try {
            work.run();
            return Optional.of(result.getFirst());
        } catch (RuntimeException e) {
            if (hardPassed && !root.isCancelRequested() && Failures.cancelled(e)) {
                return Optional.empty();
            }
            throw e;
        } finally {
            pause(timers);
        }
    }

    /** Counts {@code body} as active time but arms no deadline: for a step that must never stop halfway (publish). */
    <T> T countActive(Supplier<T> body) {
        long start = Workflow.currentTimeMillis();
        try {
            return body.get();
        } finally {
            usedMillis += Workflow.currentTimeMillis() - start;
        }
    }

    boolean softPassed() {
        return softPassed;
    }

    int activeSeconds() {
        long running = segmentStart < 0 ? 0 : Workflow.currentTimeMillis() - segmentStart;
        return (int) ((usedMillis + running) / 1000);
    }

    /** Active time left before the hard deadline, for a subagent that must end within it. */
    int hardSecondsLeft() {
        return (int) Math.max(0, hardMillis / 1000 - activeSeconds());
    }

    private CancellationScope start(CancellationScope work) {
        segmentStart = Workflow.currentTimeMillis();
        CancellationScope timers = Workflow.newCancellationScope(() -> {
            if (!softPassed && softMillis < hardMillis) { // a soft deadline at or past the hard one can't matter
                arm(softMillis - usedMillis, "soft deadline", () -> softPassed = true);
            }
            arm(hardMillis - usedMillis, "hard deadline", () -> {
                hardPassed = true;
                work.cancel("hard deadline");
            });
        });
        timers.run();
        return timers;
    }

    private void pause(CancellationScope timers) {
        usedMillis += Workflow.currentTimeMillis() - segmentStart;
        segmentStart = -1;
        timers.cancel();
    }

    private static void arm(long millisLeft, String name, Runnable onFire) {
        if (millisLeft <= 0) {
            onFire.run();
            return;
        }
        Workflow.newTimer(Duration.ofMillis(millisLeft), TimerOptions.newBuilder().setSummary(name).build())
                .handle((fired, cancelled) -> {
                    if (cancelled == null) {
                        onFire.run();
                    }
                    return null;
                });
    }
}
