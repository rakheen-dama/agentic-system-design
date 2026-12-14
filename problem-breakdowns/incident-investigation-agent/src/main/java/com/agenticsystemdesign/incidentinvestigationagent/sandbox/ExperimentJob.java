package com.agenticsystemdesign.incidentinvestigationagent.sandbox;

import java.util.Map;

/**
 * One run of an experiment the verifier asked for: the script {@code experiments/<scenario>/run.sh} of {@code repo}
 * at {@code revision} (the code a change put out, or its parent), run from the revision's root.
 *
 * @param files the revision's files by path, as the code source holds them
 */
public record ExperimentJob(String investigationId, String changeId, String scenario, String repo, String revision,
                            Map<String, String> files) {

    public ExperimentJob {
        files = Map.copyOf(files);
    }

    /** The script the scenario names, relative to the revision's root. */
    public String script() {
        return "experiments/" + scenario + "/run.sh";
    }
}
