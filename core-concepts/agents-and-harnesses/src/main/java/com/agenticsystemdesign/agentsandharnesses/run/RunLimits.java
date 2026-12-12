package com.agenticsystemdesign.agentsandharnesses.run;

import com.agenticsystemdesign.agentsandharnesses.contracts.Findings;
import com.agenticsystemdesign.agentsandharnesses.contracts.InvestigateSpec;
import com.agenticsystemdesign.agentsandharnesses.contracts.Limits;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunOutcome;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Optional;

/**
 * When a run must stop, as pure functions of what the workflow counted: turns, money, repeats, failed calls. No
 * clock, no config, no Temporal, so every decision replays identically and is unit-tested on its own. (Time limits
 * are durable timers, in {@link ActiveClock}.)
 */
public final class RunLimits {

    /** How an agent loop ended. */
    public enum Stop {
        FINISHED, TURN_CAP, HARD_DEADLINE, BUDGET, REPEATS, REPAIR_LIMIT, MODEL_FAILED;

        /** The run's status for a loop that ended this way (FINISHED goes on to verification). */
        public RunOutcome.Status status() {
            return switch (this) {
                case FINISHED -> RunOutcome.Status.DONE;
                case BUDGET -> RunOutcome.Status.BUDGET;
                default -> RunOutcome.Status.INCOMPLETE;
            };
        }
    }

    public enum Repeat { NONE, NUDGE, STOP }

    /** A subagent's repeat and repair limits: {@code InvestigateSpec} doesn't carry them, so the plan's defaults. */
    static final int SUBAGENT_REPEAT_NUDGE_AT = 3;
    static final int SUBAGENT_REPEAT_STOP_AT = 5;
    static final int SUBAGENT_REPAIR_LIMIT = 3;

    private final Limits limits;

    public RunLimits(Limits limits) {
        this.limits = limits;
    }

    /** The subagent's limits: its own turns and budget slice, one deadline (no wrap-up) at its time limit. */
    public static RunLimits forSubagent(InvestigateSpec spec) {
        return new RunLimits(new Limits(spec.maxTurns(), spec.timeLimitSeconds(), spec.timeLimitSeconds(),
                spec.budgetUsd(), SUBAGENT_REPEAT_NUDGE_AT, SUBAGENT_REPEAT_STOP_AT, SUBAGENT_REPAIR_LIMIT, 0));
    }

    public Limits limits() {
        return limits;
    }

    /** Checked before every model turn: the turn cap, then the money. */
    public Optional<Stop> beforeTurn(int turnsTaken, double spentUsd) {
        if (turnsTaken >= limits.maxTurns()) {
            return Optional.of(Stop.TURN_CAP);
        }
        if (allowance(spentUsd) <= 0) {
            return Optional.of(Stop.BUDGET);
        }
        return Optional.empty();
    }

    /**
     * What the next model call may cost at most, retries included: everything that is left. A call that doesn't
     * come back (failed for good, cancelled) is charged all of it, since nobody can say what it spent.
     */
    public double allowance(double spentUsd) {
        return Math.max(0, limits.budgetUsd() - spentUsd);
    }

    /** What to do on seeing the same call with the same result on the same workspace {@code timesSeen} times. */
    public Repeat repeat(int timesSeen) {
        if (timesSeen >= limits.repeatStopAt()) {
            return Repeat.STOP;
        }
        return timesSeen >= limits.repeatNudgeAt() ? Repeat.NUDGE : Repeat.NONE;
    }

    /** Failed calls in a row (garbled, unknown, refused, errored) after which the run gives up. */
    public boolean repairExhausted(int failuresInARow) {
        return failuresInARow >= limits.repairLimit();
    }

    /**
     * What counts as "the same call": tool + arguments + result (the tool's hash) on the same workspace. Running the
     * tests again after an edit is a different key even if the output is identical: the workspace changed.
     */
    public static String repeatKey(String resultHash, int editCount) {
        return resultHash + "@" + editCount;
    }

    /** The subagent's budget: a share of what the parent has left. */
    public static double subagentSlice(double parentAllowance, double share) {
        return Math.max(0, parentAllowance * share);
    }

    /**
     * Findings that fit in {@code maxChars}: the last text first (truncated if it must be), then the newest notes
     * that still fit, in their original order.
     */
    public static Findings capFindings(List<String> notes, String lastText, int maxChars) {
        String text = lastText == null ? "" : lastText;
        if (text.length() > maxChars) {
            text = text.substring(0, maxChars);
        }
        int left = maxChars - text.length();
        Deque<String> kept = new ArrayDeque<>();
        for (int i = notes.size() - 1; i >= 0 && notes.get(i).length() <= left; i--) {
            kept.addFirst(notes.get(i));
            left -= notes.get(i).length();
        }
        return new Findings(List.copyOf(kept), text, null);
    }
}
