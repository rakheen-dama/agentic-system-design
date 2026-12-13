package com.agenticsystemdesign.evals.component;

import com.agenticsystemdesign.evals.agent.TraceEvent;
import com.agenticsystemdesign.evals.grade.TracePredicates;
import java.util.List;

/**
 * Why an end-to-end failure happened: retrieval or generation. Two pieces of evidence decide it: whether the
 * failing trial's searches put every relevant policy in front of the model, and whether the same case passes when
 * the model is handed the relevant policies directly (the gold-context run). A retrieval miss that the gold run
 * fixes is retrieval's fault; a failure with the right documents in view, or one that gold context doesn't fix
 * either, is generation's.
 */
public final class Attribution {

    public enum Cause {
        /** The searches missed a relevant document, and with it handed over the case passes. */
        RETRIEVAL_MISS,
        /** The model had the documents (or gold context didn't help): it used them wrongly. */
        GENERATION,
        /** Not enough evidence: no relevant documents listed, or a miss without a gold-context result. */
        UNKNOWN
    }

    public record Finding(Cause cause, String explanation) { }

    private Attribution() {
    }

    /**
     * @param failingTrace     the failing end-to-end trial's trace
     * @param relevantPolicies the case's relevant policy doc ids
     * @param goldPassed       whether the same case passed with gold context; null if it wasn't run
     */
    public static Finding attribute(List<TraceEvent> failingTrace, List<String> relevantPolicies,
                                    Boolean goldPassed) {
        if (relevantPolicies.isEmpty()) {
            return new Finding(Cause.UNKNOWN, "the case lists no relevant policies");
        }
        var seen = TracePredicates.retrievedDocIds(failingTrace);
        List<String> missed = relevantPolicies.stream().filter(d -> !seen.contains(d)).toList();
        if (missed.isEmpty()) {
            return new Finding(Cause.GENERATION, "search returned every relevant policy " + relevantPolicies);
        }
        if (goldPassed == null) {
            return new Finding(Cause.UNKNOWN, "search missed " + missed + "; no gold-context result to compare");
        }
        return goldPassed
                ? new Finding(Cause.RETRIEVAL_MISS, "search missed " + missed + "; with them given, the case passes")
                : new Finding(Cause.GENERATION, "search missed " + missed + ", but the case fails with them given too");
    }
}
