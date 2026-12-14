package com.agenticsystemdesign.incidentinvestigationagent.sandbox;

import io.temporal.activity.ActivityInterface;

/** The experiment, on its own task queue: only the {@code sandbox} worker has Docker. */
@ActivityInterface(namePrefix = "Sandbox")
public interface SandboxActivities {

    String TASK_QUEUE = "sandbox";

    ExperimentResult run(ExperimentJob job);
}
