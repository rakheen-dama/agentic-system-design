package com.agenticsystemdesign.incidentinvestigationagent.sandbox;

/**
 * What the experiment printed and how it ended. Saved as evidence by the caller.
 *
 * @param exitCode -1 when it didn't run (timed out, or no sandbox)
 */
public record ExperimentResult(String revision, int exitCode, boolean timedOut, long durationMs, String output) { }
