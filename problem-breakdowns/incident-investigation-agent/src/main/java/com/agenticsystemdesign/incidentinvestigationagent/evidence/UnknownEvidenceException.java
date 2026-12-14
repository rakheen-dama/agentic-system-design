package com.agenticsystemdesign.incidentinvestigationagent.evidence;

import java.util.List;

/** A citation named evidence this investigation doesn't have. */
public class UnknownEvidenceException extends RuntimeException {

    private final List<Integer> missing;

    public UnknownEvidenceException(String investigationId, List<Integer> missing) {
        super("investigation " + investigationId + " has no evidence "
                + missing.stream().map(Evidence::ref).toList());
        this.missing = List.copyOf(missing);
    }

    public List<Integer> missing() {
        return missing;
    }
}
