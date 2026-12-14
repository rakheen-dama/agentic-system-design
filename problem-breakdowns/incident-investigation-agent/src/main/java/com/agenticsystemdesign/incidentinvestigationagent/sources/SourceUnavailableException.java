package com.agenticsystemdesign.incidentinvestigationagent.sources;

import com.agenticsystemdesign.incidentinvestigationagent.world.SourceKind;

/**
 * A source system didn't answer. Never turned into an empty result: "no errors" and "couldn't ask" are different
 * findings, so the tool layer reports it as UNAVAILABLE.
 */
public class SourceUnavailableException extends RuntimeException {

    private final SourceKind source;

    public SourceUnavailableException(SourceKind source, String message) {
        super(message);
        this.source = source;
    }

    public SourceKind source() {
        return source;
    }
}
