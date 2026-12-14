package com.agenticsystemdesign.incidentinvestigationagent.sandbox;

import org.springframework.stereotype.Component;

/** Placeholder (WP0): runs nothing and says so. WP-W replaces it with the hardened Docker sandbox. */
@Component
public class StubSandbox implements Sandbox {

    @Override
    public ExperimentResult run(ExperimentJob job) {
        return new ExperimentResult(job.revision(), -1, false, 0, "sandbox not available in this build");
    }
}
