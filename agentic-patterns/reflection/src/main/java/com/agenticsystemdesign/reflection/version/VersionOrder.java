package com.agenticsystemdesign.reflection.version;

import com.agenticsystemdesign.reflection.check.CodeFailure;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * When one version is better than another: when it fixes something and breaks nothing of the same rank. Code failures
 * rank above the critic's findings. There is no score.
 * A tie or a trade-off is no improvement, and what code found outranks what the critic found.
 */
public final class VersionOrder {

    /** What is known to be wrong with a version. */
    public record Standing(Set<CodeFailure> failures, Set<OpenPoint> open) { }

    private VersionOrder() { }

    public static boolean better(Standing a, Standing b) {
        if (!a.failures.equals(b.failures)) {
            return strictSubset(a.failures, b.failures);
        }
        return a.failures.isEmpty() && strictSubset(a.open, b.open); // with failures left, neither was reviewed
    }

    private static boolean strictSubset(Set<?> a, Set<?> b) {
        return a.size() < b.size() && b.containsAll(a);
    }

    /** Why a version isn't the best one, in words. */
    static String whyNot(Standing version, Standing best, int bestNumber) {
        boolean byCode = !version.failures.equals(best.failures);
        Set<?> adds = minus(byCode ? version.failures : version.open, byCode ? best.failures : best.open);
        Set<?> fixes = minus(byCode ? best.failures : best.open, byCode ? version.failures : version.open);
        if (adds.isEmpty() && fixes.isEmpty()) {
            return "no better than version " + bestNumber + ", and a tie changes nothing";
        }
        return "compared with version " + bestNumber + " it adds " + adds
                + (fixes.isEmpty() ? "" : ", which its fix of " + fixes + " doesn't pay for");
    }

    private static Set<?> minus(Set<?> a, Set<?> b) {
        Set<Object> rest = new LinkedHashSet<>(a);
        rest.removeAll(b);
        return rest;
    }
}
