package com.agenticsystemdesign.incidentinvestigationagent.sources;

import java.time.Instant;

/** One point of a metric series. */
public record Sample(Instant ts, double value) { }
