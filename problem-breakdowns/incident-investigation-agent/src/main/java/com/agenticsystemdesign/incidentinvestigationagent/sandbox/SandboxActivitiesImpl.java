package com.agenticsystemdesign.incidentinvestigationagent.sandbox;

import org.springframework.stereotype.Component;

/** Runs the job in the {@link Sandbox}. */
@Component
public class SandboxActivitiesImpl implements SandboxActivities {

    private final Sandbox sandbox;

    SandboxActivitiesImpl(Sandbox sandbox) {
        this.sandbox = sandbox;
    }

    @Override
    public ExperimentResult run(ExperimentJob job) {
        return sandbox.run(job);
    }
}
