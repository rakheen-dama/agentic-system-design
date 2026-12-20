package com.agenticsystemdesign.reflection.version;

import java.util.Optional;

/** Decides, after each version, whether to go on. The model is never asked whether it is finished. */
public final class StopRule {

    public static final int MAX_REVISIONS = 3;

    private static final int MAX_WITHOUT_PROGRESS = 2;

    private StopRule() { }

    /** The first reason that applies, or empty to revise once more, from the best version. */
    public static Optional<StopReason> check(VersionHistory history) {
        Version best = history.best();
        if (best.failures().isEmpty() && history.open(best).isEmpty()) {
            return Optional.of(StopReason.PASSED);
        }
        if (best.failures().isEmpty() && history.findingsIn(best).isEmpty()) {
            return Optional.of(StopReason.NOTHING_TO_FIX);
        }
        if (history.revisionsWithoutProgress() >= MAX_WITHOUT_PROGRESS) {
            return Optional.of(StopReason.NO_IMPROVEMENT);
        }
        if (history.versions().size() > MAX_REVISIONS) {
            return Optional.of(StopReason.ROUND_CAP);
        }
        return Optional.empty();
    }
}
