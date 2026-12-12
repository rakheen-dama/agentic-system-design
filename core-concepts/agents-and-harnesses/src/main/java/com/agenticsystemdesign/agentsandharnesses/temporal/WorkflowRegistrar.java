package com.agenticsystemdesign.agentsandharnesses.temporal;

import io.temporal.worker.Worker;

/**
 * Registers the workflow implementations on the {@code agent-runs} worker. Exactly one bean: the skeleton's stub
 * is a {@code @Fallback}, so the real one (run package) replaces it by existing.
 */
@FunctionalInterface
public interface WorkflowRegistrar {

    void registerOn(Worker agentRuns);
}
