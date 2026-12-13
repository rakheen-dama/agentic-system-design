package com.agenticsystemdesign.agentsandharnesses.run;

import com.agenticsystemdesign.agentsandharnesses.contracts.Findings;
import com.agenticsystemdesign.agentsandharnesses.contracts.Limits;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunOutcome;
import java.time.Duration;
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
        FINISHED, TURN_CAP, HARD_DEADLINE, BUDGET, REPEATS, REPAIR_LIMIT, MODEL_FAILED,
        /** An edit's activity failed for good: whether it was recorded is unknown, so the workspace is too. */
        EDIT_LOST;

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

    /**
     * Times a run rebases onto a base that moved and asks again. Each time a teammate merged while a maintainer
     * looked; past this many, the run stops (INCOMPLETE) rather than chase a busy branch for weeks.
     */
    public static final int MAX_REBASES = 3;

    /** Room past its active time and its approval waits for a run's publishing, retries and worker outages. */
    private static final Duration SLACK = Duration.ofDays(1);

    private final Limits limits;

    public RunLimits(Limits limits) {
        this.limits = limits;
    }

    /**
     * How long after its parent's hard deadline a subagent's own one fires. The parent's deadline is what stops the
     * subagent (it cancels the child and waits for it); the child's own timer is a backstop, kept clear of the
     * parent's so the two never race to stop the same call.
     */
    static final int SUBAGENT_BACKSTOP_SECONDS = 5;

    /**
     * The limits of a subagent the run {@code parent} starts: its own turn cap, its budget slice, one deadline (no
     * wrap-up) just past the parent's remaining active time ({@link #SUBAGENT_BACKSTOP_SECONDS}), and the parent's
     * repeat, repair, reply and parallel limits. It may start no subagent of its own and waits for no approval.
     */
    public static Limits forSubagent(Limits parent, double sliceUsd, int secondsLeft) {
        int backstop = secondsLeft + SUBAGENT_BACKSTOP_SECONDS;
        return new Limits(parent.subagent().maxTurns(), backstop, backstop, sliceUsd, parent.repeatNudgeAt(),
                parent.repeatStopAt(), parent.repairLimit(), parent.replyTokens(), parent.maxParallelTools(), 0,
                null);
    }

    public Limits limits() {
        return limits;
    }

    /**
     * The longest a run can live: its active time, every approval wait it may make (one per proposal, at most
     * {@link #MAX_REBASES} + 1), and a day of slack. Set as the workflow's execution timeout, so Temporal closes
     * the run by then whatever happens to it, and a slot row ({@code AdmissionActivities}) can expire at it.
     */
    public static Duration executionTimeout(Limits limits) {
        return Duration.ofSeconds(limits.hardDeadlineSeconds())
                .plus(Duration.ofSeconds(limits.approvalTimeoutSeconds()).multipliedBy(MAX_REBASES + 1L))
                .plus(SLACK);
    }

    /** Checked before every model turn: the turn cap, then the money the budget has counted. */
    public Optional<Stop> beforeTurn(int turnsTaken, double reservedUsd) {
        if (turnsTaken >= limits.maxTurns()) {
            return Optional.of(Stop.TURN_CAP);
        }
        if (allowance(reservedUsd) <= 0) {
            return Optional.of(Stop.BUDGET);
        }
        return Optional.empty();
    }

    /**
     * What the next model attempt may cost at most, its in-process retries included: everything the budget has not
     * counted yet.
     */
    public double allowance(double reservedUsd) {
        return Math.max(0, limits.budgetUsd() - reservedUsd);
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
     * that still fit, in their original order. The spend is reported whole: the parent is charged what was reserved.
     */
    public static Findings capFindings(List<String> notes, String lastText, int maxChars, double spentUsd,
                                       double reservedUsd) {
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
        return new Findings(List.copyOf(kept), text, null, spentUsd, reservedUsd);
    }
}
