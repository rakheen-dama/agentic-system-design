package com.agenticsystemdesign.incidentinvestigationagent.sandbox;

/**
 * What the experiment printed and how it ended. Saved as evidence by the caller.
 *
 * @param exitCode -1 when it didn't run (no Docker, no image): {@code output} says why
 */
public record ExperimentResult(String revision, int exitCode, boolean timedOut, long durationMs, String output) {

    static ExperimentResult notRun(String revision, String why) {
        return new ExperimentResult(revision, -1, false, 0, why);
    }

    public boolean ran() {
        return exitCode != -1 || timedOut;
    }
}
