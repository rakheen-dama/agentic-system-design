package com.agenticsystemdesign.incidentinvestigationagent.sandbox;

/**
 * One experiment the verifier asked for: run the captured request of {@code scenario} against {@code repo} at
 * {@code revision} (the code a change put out, or its parent).
 */
public record ExperimentJob(String investigationId, String changeId, String scenario, String repo,
                            String revision) { }
