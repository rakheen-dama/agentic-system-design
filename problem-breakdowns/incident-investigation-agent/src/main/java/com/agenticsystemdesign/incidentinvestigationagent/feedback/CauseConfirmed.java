package com.agenticsystemdesign.incidentinvestigationagent.feedback;

/**
 * Published (Spring application event, after commit) when a responder confirms an investigation's cause. Learning
 * listens: it writes the note (what helped) or, when the agent was wrong, a CANDIDATE eval case from the preserved
 * window.
 */
public record CauseConfirmed(String investigationId) { }
