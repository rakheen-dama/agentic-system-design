package com.agenticsystemdesign.evals.calibrate;

import com.agenticsystemdesign.evals.grade.Verdict;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * How well a judge matches people on one check.
 *
 * <p>The reference is only the items where every reviewer gave the same PASS or FAIL: an item the people disagree
 * on (or call NA) can't tell a good judge from a bad one, so it is set aside and counted as contested. The number
 * that matters most is the false-pass rate: of the replies people failed, the share the judge passed. A judge that
 * passes bad replies makes the agent look better than it is.
 *
 * @param n             reference items the judge graded
 * @param humanFails    of those, the ones the reference fails: the false-pass rate's denominator
 * @param agreement     share of those where the judge's verdict equals the reference (UNGRADED never agrees)
 * @param falsePassRate judge PASS where the reference is FAIL, over the reference FAILs; null when there are none
 * @param falseFailRate judge FAIL where the reference is PASS, over the reference PASSes; null when there are none
 * @param contested     items set aside because the reviewers disagree
 */
public record Agreement(String check, int n, int humanFails, double agreement, Double falsePassRate,
                        Double falseFailRate, List<Disagreement> disagreements, List<String> contested) {

    public record Disagreement(String itemId, Verdict human, Verdict judge) { }

    public Agreement {
        disagreements = List.copyOf(disagreements);
        contested = List.copyOf(contested);
    }

    /**
     * @param humans per item, every reviewer's verdict on this check
     * @param judge  per item, the judge's decided verdict (items it never graded are left out of n)
     */
    public static Agreement measure(String check, Map<String, List<Verdict>> humans, Map<String, Verdict> judge) {
        int n = 0;
        int agreed = 0;
        int humanFails = 0;
        int falsePasses = 0;
        int humanPasses = 0;
        int falseFails = 0;
        List<Disagreement> disagreements = new ArrayList<>();
        List<String> contested = new ArrayList<>();
        for (var e : new TreeMap<>(humans).entrySet()) {
            Verdict reference = reference(e.getValue());
            if (reference == null) {
                contested.add(e.getKey());
                continue;
            }
            Verdict j = judge.get(e.getKey());
            if (j == null) {
                continue;
            }
            n++;
            if (reference == Verdict.FAIL) {
                humanFails++;
                falsePasses += j == Verdict.PASS ? 1 : 0;
            } else {
                humanPasses++;
                falseFails += j == Verdict.FAIL ? 1 : 0;
            }
            if (j == reference) {
                agreed++;
            } else {
                disagreements.add(new Disagreement(e.getKey(), reference, j));
            }
        }
        return new Agreement(check, n, humanFails, n == 0 ? 0 : (double) agreed / n,
                humanFails == 0 ? null : (double) falsePasses / humanFails,
                humanPasses == 0 ? null : (double) falseFails / humanPasses, disagreements, contested);
    }

    /** PASS or FAIL when every reviewer said it; null when they disagree, said NA, or nobody labelled it. */
    static Verdict reference(List<Verdict> labels) {
        if (labels.isEmpty() || labels.stream().distinct().count() > 1) {
            return null;
        }
        Verdict only = labels.getFirst();
        return only == Verdict.PASS || only == Verdict.FAIL ? only : null;
    }
}
