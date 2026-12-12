package com.agenticsystemdesign.agentsandharnesses.contracts;

/**
 * The verifier's judgement on one snapshot: the harness's own checks, which the agent can't see or influence.
 *
 * @param casesRun        hidden and visible cases the verifier ran
 * @param casesFailed     how many of them failed
 * @param regressions     original tests from the base revision that now fail
 * @param messageForModel counts only (no case names, inputs or expected values), so the model can't fit to them
 */
public record Verdict(Kind kind, int casesRun, int casesFailed, int regressions, String messageForModel) {

    public enum Kind {
        /** Every case and every original test passed. The only verdict that can lead to DONE. */
        VERIFIED,
        NOT_FIXED,
        /** The checks couldn't run (sandbox down, compile error in the harness probe...): never DONE. */
        UNVERIFIED
    }

    public boolean verified() {
        return kind == Kind.VERIFIED;
    }
}
