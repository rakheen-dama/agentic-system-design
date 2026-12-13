package com.agenticsystemdesign.agentsandharnesses.run;

import com.agenticsystemdesign.agentsandharnesses.temporal.WorkflowRegistrar;
import io.temporal.worker.Worker;
import org.springframework.stereotype.Component;

/**
 * Registers the run and the subagent on the {@code agent-runs} worker. They read no settings: everything a run
 * needs is frozen in its input ({@code TaskSpec}, {@code InvestigateSpec}).
 */
@Component
public class RunWorkflows implements WorkflowRegistrar {

    @Override
    public void registerOn(Worker agentRuns) {
        agentRuns.registerWorkflowImplementationTypes(AgentRunWorkflowImpl.class, InvestigateWorkflowImpl.class);
    }
}
