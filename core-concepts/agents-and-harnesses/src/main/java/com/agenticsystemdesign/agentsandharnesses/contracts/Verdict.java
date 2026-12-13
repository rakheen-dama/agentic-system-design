package com.agenticsystemdesign.agentsandharnesses.contracts;

/**
 * The verifier's judgement on one snapshot: the harness's own checks, which the agent can't see or influence. The
 * checks (the issue's own case, hidden cases, hidden regression cases) are the only gate.
 *
 * @param casesRun        hidden and visible cases the verifier ran, the hidden regression cases included
 * @param casesFailed     how many of them failed
 * @param regressions     advisory, never a gate: the base revision's original tests that fail on the snapshot (other
 *                        open issues' tests included), as their runner reported it; -1 if they weren't run or didn't
 *                        run to the end. The agent's code shares their JVM and could print any result, so the hidden
 *                        regression cases decide, not this
 * @param messageForModel counts only (no case names, inputs or expected values), so the model can't fit to them
 */
public record Verdict(Kind kind, int casesRun, int casesFailed, int regressions, String messageForModel) {

    public enum Kind {
        /** Every one of the harness's checks passed. The only verdict that can lead to DONE. */
        VERIFIED,
        NOT_FIXED,
        /** The checks couldn't run (sandbox down, compile error in the harness probe...): never DONE. */
        UNVERIFIED
    }

    public boolean verified() {
        return kind == Kind.VERIFIED;
    }
}
