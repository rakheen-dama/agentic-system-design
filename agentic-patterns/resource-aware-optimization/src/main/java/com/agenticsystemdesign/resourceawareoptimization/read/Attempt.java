package com.agenticsystemdesign.resourceawareoptimization.read;

import com.agenticsystemdesign.resourceawareoptimization.check.Verdict;

/**
 * One tier's go at one order, for the record. How it ended follows from the verdict: {@code PASSED} takes a
 * {@link Verdict.Passed}, which only the check can make.
 *
 * @param verdict      the check's, or null when there were no lines to check
 * @param problem      why there were none, or null
 * @param costUsd      what the run was charged, failed tries included: shadow or billed, see {@link Tier.Id#billed()}
 * @param modelMs      how long the model worked on its reply; for a provider that doesn't say, how long we waited
 */
public record Attempt(Tier.Id tier, boolean sent, Verdict verdict, String problem, double costUsd, int outputTokens,
                      long modelMs) {

    public enum Outcome {
        PASSED,
        FAILED_CHECK,
        /** A call was sent and paid for, and gave no order lines. */
        UNUSABLE,
        /** A limit refused the call: it cost nothing. */
        NOT_SENT
    }

    static Attempt notSent(Tier.Id tier, String why) {
        return new Attempt(tier, false, null, why, 0, 0, 0);
    }

    public Outcome outcome() {
        return switch (verdict) {
            case Verdict.Passed passed -> Outcome.PASSED;
            case Verdict.Failed failed -> Outcome.FAILED_CHECK;
            case null -> sent ? Outcome.UNUSABLE : Outcome.NOT_SENT;
        };
    }

    /** Why the next tier is asked; null when the reading passed. */
    public String reason() {
        return verdict instanceof Verdict.Failed failed ? failed.why() : problem;
    }
}
