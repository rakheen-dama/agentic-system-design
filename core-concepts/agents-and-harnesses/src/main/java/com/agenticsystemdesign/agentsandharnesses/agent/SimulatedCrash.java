package com.agenticsystemdesign.agentsandharnesses.agent;

/**
 * Fault injection: the worker "dies" right after saving a step. It is an Error so nothing in the harness catches
 * it on the way out: the task keeps its RUNNING status and lease, exactly as if the process had been killed.
 */
public class SimulatedCrash extends Error {

    public SimulatedCrash(String worker, String taskId, int step) {
        super(worker + " crashed (simulated) after step " + step + " of " + taskId);
    }
}
