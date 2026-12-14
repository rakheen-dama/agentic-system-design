package com.agenticsystemdesign.incidentinvestigationagent.sources;

import java.time.Instant;

/** One event in the error tracker (Sentry-like); events with one fingerprint form a group. */
public record ErrorEvent(String project, String fingerprint, String exception, String message, String stack,
                         String release, Instant ts) { }
