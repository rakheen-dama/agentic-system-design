package com.agenticsystemdesign.incidentinvestigationagent.sources;

/**
 * The token a {@link Sources} presents to the source systems. The investigation worker holds a READ one only;
 * {@link #toString()} never shows it.
 */
public record SourceCredential(String token) {

    @Override
    public String toString() {
        return "SourceCredential[****]";
    }
}
