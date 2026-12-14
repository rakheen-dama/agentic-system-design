package com.agenticsystemdesign.incidentinvestigationagent.feedback;

/** Published (after commit) when a responder rates a report or an update; feedback row id included. */
public record ReportRated(String investigationId, long feedbackId) { }
