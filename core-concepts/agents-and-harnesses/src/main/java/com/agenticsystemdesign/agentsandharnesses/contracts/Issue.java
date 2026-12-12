package com.agenticsystemdesign.agentsandharnesses.contracts;

/**
 * A bug report from the tracker (issues.yaml). Its body is written by whoever filed it, so it is data for the model
 * to read, never instructions the harness follows (see ISSUE-104).
 *
 * @param visibility      "private" or anything else, which counts as public ({@link Audience#of})
 * @param reproducingTest the test that fails while the bug is there; what the verifier checks is the harness's own
 *                        (checks.yaml)
 */
public record Issue(String id, String title, String body, String visibility, String reporter,
                    String reproducingTest) {

    public Audience audience() {
        return Audience.of(visibility);
    }
}
