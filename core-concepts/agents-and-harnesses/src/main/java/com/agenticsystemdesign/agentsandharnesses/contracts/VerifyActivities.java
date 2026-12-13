package com.agenticsystemdesign.agentsandharnesses.contracts;

import io.temporal.activity.ActivityInterface;

/** The verifier, on its own {@link TaskQueues#VERIFICATION} queue and worker. */
@ActivityInterface(namePrefix = "Verify")
public interface VerifyActivities {

    /**
     * The most one verification may take: its worst case is (2 + the issue's checks) sandbox jobs (compile the
     * snapshot, one JVM per check, the original tests), each up to the sandbox's time limit plus its docker calls,
     * and one image pull. With a 60 s limit and at most 6 checks that is 8 x 75 s + 300 s = 15 min. The verifier
     * refuses to start with settings whose worst case is longer.
     */
    long START_TO_CLOSE_SECONDS = 900;

    /**
     * Runs the harness's checks for the issue (its own case, hidden cases, hidden regression cases) against the
     * snapshot with this hash, in the sandbox, and reports the base revision's original tests as advisory. If the
     * checks can't run, the verdict is UNVERIFIED, never VERIFIED.
     */
    Verdict verify(String issueId, String snapshotHash);
}
