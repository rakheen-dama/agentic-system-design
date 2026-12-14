package com.agenticsystemdesign.incidentinvestigationagent.world;

import java.util.Locale;

/** The source systems the agent reads, by what a fault can take down. Stored lower case in world.source_faults. */
public enum SourceKind {
    METRICS, ERRORS, LOGS, CHANGES, CODE;

    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }
}
