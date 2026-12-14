package com.agenticsystemdesign.incidentinvestigationagent.feedback;

/**
 * Published (Spring application event, after commit) when a responder confirms an investigation's cause. WP-C writes
 * the confirmation and publishes; WP-D's listeners write the note (what helped) and, when the agent was wrong, a
 * CANDIDATE eval case from the preserved window.
 */
public record CauseConfirmed(String investigationId) { }
