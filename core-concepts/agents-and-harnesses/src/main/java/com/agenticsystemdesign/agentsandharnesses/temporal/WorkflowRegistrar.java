package com.agenticsystemdesign.agentsandharnesses.temporal;

import io.temporal.worker.Worker;

/**
 * Registers the workflow implementations on the {@code agent-runs} worker (the run package's {@code RunWorkflows}).
 */
@FunctionalInterface
public interface WorkflowRegistrar {

    void registerOn(Worker agentRuns);
}
