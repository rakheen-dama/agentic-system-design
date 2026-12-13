package com.agenticsystemdesign.evals.evalset;

import com.agenticsystemdesign.evals.compare.Scorecard;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * What the active set covers, against the scorecard's {@code coverage} limits: cases per category (a set of easy
 * COMMON cases alone scores well and proves little) and how many are still held out (the only cases whose score
 * hasn't been tuned towards). A warning doesn't stop a run; it says what the numbers can't show.
 */
public record Coverage(Map<Category, Count> categories, int tuning, int heldOut, List<String> warnings) {

    public record Count(int tuning, int heldOut) {

        public int total() {
            return tuning + heldOut;
        }
    }

    public static Coverage of(List<StoredCase> active, Scorecard.Coverage limits) {
        Map<Category, Count> categories = new EnumMap<>(Category.class);
        for (Category category : Category.values()) {
            int tuning = count(active, category, Split.TUNING);
            int heldOut = count(active, category, Split.HELD_OUT);
            categories.put(category, new Count(tuning, heldOut));
        }
        List<String> warnings = new ArrayList<>();
        categories.forEach((category, count) -> {
            if (count.total() < limits.minCasesPerCategory()) {
                warnings.add("only " + count.total() + " " + category + (count.total() == 1 ? " case" : " cases")
                        + " (the scorecard asks for " + limits.minCasesPerCategory() + ")");
            }
        });
        int heldOut = (int) active.stream().filter(c -> c.split() == Split.HELD_OUT).count();
        if (heldOut < limits.minHeldOut()) {
            warnings.add("held-out has " + heldOut + " < " + limits.minHeldOut()
                    + ": too few unseen cases to tell a real gain from overfitting");
        }
        return new Coverage(categories, active.size() - heldOut, heldOut, List.copyOf(warnings));
    }

    private static int count(List<StoredCase> active, Category category, Split split) {
        return (int) active.stream().filter(c -> c.body().category() == category && c.split() == split).count();
    }
}
