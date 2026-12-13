/**
 * Components 1, 2, 10 and the approval wait of 9: intake and admission, the durable run, and the subagent.
 *
 * <p>A run is a Temporal workflow ({@link com.agenticsystemdesign.agentsandharnesses.run.AgentRunWorkflowImpl}), so
 * the engine owns its state: it survives any process dying, and waiting a week for a maintainer costs a timer, not a
 * worker. Everything in a workflow class is deterministic (workflow time, durable timers, no config reads);
 * everything that touches the world is an activity with its retry policy in
 * {@link com.agenticsystemdesign.agentsandharnesses.run.ActivityPolicies}. When a run stops is decided by
 * {@link com.agenticsystemdesign.agentsandharnesses.run.RunLimits} (pure) and
 * {@link com.agenticsystemdesign.agentsandharnesses.run.ActiveClock} (deadlines on active time).
 */
package com.agenticsystemdesign.agentsandharnesses.run;
