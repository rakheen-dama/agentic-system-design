package com.agenticsystemdesign.incidentinvestigationagent.sources;

import java.time.Instant;
import java.util.Map;

/** One line in a log stream. Its text is written by production code and by whatever it echoes: untrusted. */
public record LogLine(String stream, String level, Instant ts, String message, Map<String, String> fields) { }
