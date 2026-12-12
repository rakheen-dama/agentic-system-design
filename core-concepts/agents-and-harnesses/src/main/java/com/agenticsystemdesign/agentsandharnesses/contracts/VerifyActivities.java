package com.agenticsystemdesign.agentsandharnesses.contracts;

import io.temporal.activity.ActivityInterface;

/** The verifier, on its own {@link TaskQueues#VERIFICATION} queue and worker. */
@ActivityInterface(namePrefix = "Verify")
public interface VerifyActivities {

    /**
     * Runs the harness's checks for the issue (hidden cases and the base revision's original tests) against the
     * snapshot with this hash, in the sandbox. If the checks can't run, the verdict is UNVERIFIED, never VERIFIED.
     */
    Verdict verify(String issueId, String snapshotHash);
}
