package com.agenticsystemdesign.incidentinvestigationagent.catalog;

/** An edge in the service graph: {@code source} depends on {@code target}. */
public record Relationship(String source, String target, Kind kind) {

    public enum Kind { CALLS, USES_DB, READS_CACHE }
}
