package com.agenticsystemdesign.agentsandharnesses.gateway;

/**
 * Who is making a call: the task (which pays), the attempt (the fencing token of the worker's claim), the worker,
 * and the agent inside it (main or subagent). The trace records every call under it.
 */
public record RunScope(String taskId, int attempt, String worker, String agent) {

    public RunScope withAgent(String a) {
        return new RunScope(taskId, attempt, worker, a);
    }
}
