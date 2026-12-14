package com.agenticsystemdesign.personalassistant.task;

import java.util.Optional;

/**
 * The harness's limits on one turn of a task: from a user message to the next. Pure: the task workflow counts, this
 * class decides.
 *
 * <p>Guarantee: <b>a run ends</b>. It stops after {@code maxSteps} model calls, after {@code runTimeoutMillis} of
 * active time (model calls and tools; waiting on the user doesn't count), or after {@code repairLimit} failed calls in a
 * row (garbled, refused by the gate, or failed). A run that waits on a card can span several user messages; each
 * message starts a new allowance ({@link #newTurn}), as seen live: "The dinner." hit a limit spent before it. The harness, not the model, writes what the user is told then.
 */
public final class LoopGuard {

    /** Why a run stopped short of an answer. Only the first three are counted here; the guard names the rest. */
    public enum Stop { STEP_LIMIT, TIME_LIMIT, REPAIR_LIMIT, BUDGET, CONTEXT, MODEL_DOWN, FAILED }

    private final int maxSteps;
    private final long runTimeoutMillis;
    private final int repairLimit;
    private int steps;
    private long activeMillis;
    private int failuresInARow;

    public LoopGuard(int maxSteps, long runTimeoutMillis, int repairLimit) {
        this.maxSteps = maxSteps;
        this.runTimeoutMillis = runTimeoutMillis;
        this.repairLimit = repairLimit;
    }

    /** The user wrote: a new allowance of steps, time and repairs. */
    public void newTurn() {
        steps = 0;
        activeMillis = 0;
        failuresInARow = 0;
    }

    public void stepped() {
        steps++;
    }

    public void worked(long millis) {
        activeMillis += millis;
    }

    public void failed() {
        failuresInARow++;
    }

    public void succeeded() {
        failuresInARow = 0;
    }

    public Optional<Stop> stop() {
        if (failuresInARow >= repairLimit) {
            return Optional.of(Stop.REPAIR_LIMIT);
        }
        if (steps >= maxSteps) {
            return Optional.of(Stop.STEP_LIMIT);
        }
        return activeMillis >= runTimeoutMillis ? Optional.of(Stop.TIME_LIMIT) : Optional.empty();
    }

    /** What the user is told, written by the harness. */
    public static String message(Stop stop) {
        String why = switch (stop) {
            case STEP_LIMIT -> "it took more steps than I may take in one go";
            case TIME_LIMIT -> "it took longer than I may work in one go";
            case REPAIR_LIMIT -> "my tool calls kept failing";
            case BUDGET -> "this task has used its budget";
            case CONTEXT -> "the task's details no longer fit what I can read at once";
            case MODEL_DOWN -> "the model isn't answering right now";
            case FAILED -> "something went wrong on my side";
        };
        return "I stopped working on this for now: " + why + ". Tell me how you'd like to go on.";
    }
}
