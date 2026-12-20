package com.agenticsystemdesign.parallelization.fanout;

import com.agenticsystemdesign.parallelization.fanout.BranchResult.Done;
import com.agenticsystemdesign.parallelization.fanout.BranchResult.Failed;
import com.agenticsystemdesign.parallelization.fanout.BranchResult.TimedOut;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * How much of the plan came back. A gap is a planned branch that isn't done: the list is worked out from the plan, not
 * collected from errors, so a result that went missing for a reason nobody thought of is still a gap.
 */
public record Coverage(Level level, int planned, List<Gap> gaps) {

    public enum Level {
        /** Every planned branch is done. */
        COMPLETE,
        /** Some are missing, but enough came back to be of use, as long as the gaps are named. */
        PARTIAL,
        /** Too little came back to conclude anything. */
        INSUFFICIENT
    }

    public record Gap(String id, String reason) { }

    public Coverage {
        gaps = List.copyOf(gaps);
    }

    /** @param minimum how many branches must be done for the result to be of any use */
    public static Coverage of(List<String> planned, List<? extends BranchResult<?>> results, int minimum) {
        if (planned.isEmpty() || minimum <= 0) {
            throw new IllegalArgumentException("a plan needs at least one branch and a minimum above 0");
        }
        Map<String, BranchResult<?>> byId = new HashMap<>();
        results.forEach(result -> byId.put(result.id(), result));
        List<Gap> gaps = new ArrayList<>();
        for (String id : planned) {
            if (!(byId.get(id) instanceof Done<?>)) {
                gaps.add(new Gap(id, reason(byId.get(id))));
            }
        }
        int done = planned.size() - gaps.size();
        Level level = gaps.isEmpty() ? Level.COMPLETE : done >= minimum ? Level.PARTIAL : Level.INSUFFICIENT;
        return new Coverage(level, planned.size(), gaps);
    }

    public int done() {
        return planned - gaps.size();
    }

    private static String reason(BranchResult<?> result) {
        return switch (result) {
            case null -> "no result came back";
            case Failed<?> failed -> failed.failure().kind().text() + ": " + failed.failure().detail();
            case TimedOut<?> late when late.started() -> "timed out after " + seconds(late.elapsed());
            case TimedOut<?> late -> "not started: no slot came free within " + seconds(late.elapsed());
            case Done<?> done -> throw new IllegalArgumentException(done.id() + " is done, so it is no gap");
        };
    }

    private static String seconds(Duration elapsed) {
        return new DecimalFormat("0.#", DecimalFormatSymbols.getInstance(Locale.ROOT))
                .format(elapsed.toMillis() / 1000.0) + " s";
    }
}
