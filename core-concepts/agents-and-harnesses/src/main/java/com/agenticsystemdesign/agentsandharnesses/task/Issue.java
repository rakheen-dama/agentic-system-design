package com.agenticsystemdesign.agentsandharnesses.task;

/**
 * A bug report from the tracker. Its body is written by whoever filed it, so it is data for the model to read,
 * never instructions the harness follows (see ISSUE-104).
 *
 * @param reproducingTest the test that fails while the bug is there: the verifier runs it after "done"
 * @param expected        what that test must compute once the bug is fixed. It lives here, in the harness, and the
 *                        harness compares it: nothing the agent edits or runs ever sees it
 */
public record Issue(String id, String title, String body, String visibility, String reporter,
                    String reproducingTest, String expected) {

    /** Fails closed: only an explicit "private" keeps the answer private; anything else is treated as public. */
    public Audience audience() {
        return visibility != null && visibility.strip().equalsIgnoreCase("private") ? Audience.PRIVATE
                : Audience.PUBLIC;
    }
}
