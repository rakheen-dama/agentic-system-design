package com.agenticsystemdesign.rag.investigate;

import com.agenticsystemdesign.rag.investigate.Investigation.Outcome;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Optional;

/**
 * The limits that make an agentic loop safe to run for someone: how many model turns, how long on the clock, and
 * how many malformed calls in a row. Checked <em>before</em> each model call and each tool call, so a cap stops
 * the next step from starting rather than noticing afterwards. (The dollar cap is the run's budget, which the
 * gateway checks before each call in the same way.)
 */
final class InvestigationCaps {

    /** Why the loop stopped instead of the model finishing. */
    record Stop(Outcome outcome, String reason) { }

    private final int maxSteps;
    private final int repairLimit;
    private final Duration timeLimit;
    private final InstantSource clock;
    private final Instant deadline;

    InvestigationCaps(int maxSteps, int repairLimit, Duration timeLimit, InstantSource clock) {
        this.maxSteps = maxSteps;
        this.repairLimit = repairLimit;
        this.timeLimit = timeLimit;
        this.clock = clock;
        this.deadline = clock.instant().plus(timeLimit);
    }

    /**
     * @param stepsTaken       model turns already made
     * @param malformedInARow  malformed tool calls since the last good one
     */
    Optional<Stop> beforeModelCall(int stepsTaken, int malformedInARow) {
        if (malformedInARow >= repairLimit) {
            return Optional.of(new Stop(Outcome.REPAIR_LIMIT,
                    "%d malformed tool calls in a row (repair limit %d)".formatted(malformedInARow, repairLimit)));
        }
        if (stepsTaken >= maxSteps) {
            return Optional.of(new Stop(Outcome.STEP_LIMIT, "reached %d model turns (step limit)".formatted(maxSteps)));
        }
        return beforeToolCall();
    }

    /** Before each tool call of a reply: the repair limit holds inside one reply too (found in review). */
    Optional<Stop> beforeToolCall(int malformedInARow) {
        if (malformedInARow >= repairLimit) {
            return Optional.of(new Stop(Outcome.REPAIR_LIMIT,
                    "%d malformed tool calls in a row (repair limit %d)".formatted(malformedInARow, repairLimit)));
        }
        return beforeToolCall();
    }

    Optional<Stop> beforeToolCall() {
        if (!clock.instant().isBefore(deadline)) {
            return Optional.of(new Stop(Outcome.TIME_LIMIT, "ran for its time limit of %ds".formatted(
                    timeLimit.toSeconds())));
        }
        return Optional.empty();
    }
}
