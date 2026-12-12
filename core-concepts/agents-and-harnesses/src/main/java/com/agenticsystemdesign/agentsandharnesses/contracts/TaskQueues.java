package com.agenticsystemdesign.agentsandharnesses.contracts;

/**
 * The three task queues. Separate queues give separate workers, so each can have its own limits and, in production,
 * its own process and credentials.
 */
public final class TaskQueues {

    /** Workflows (runs and subagents) and the tool, change, admission and record activities. */
    public static final String AGENT_RUNS = "agent-runs";

    /** Model calls only, rate-limited by the server across every worker ({@code agent.temporal.model-calls-per-second}). */
    public static final String MODEL_CALLS = "model-calls";

    /** The verifier: its own worker, outside the agent's reach. Production gives it its own service and credentials. */
    public static final String VERIFICATION = "verification";

    private TaskQueues() {
    }
}
