package com.agenticsystemdesign.agentsandharnesses.run;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.temporal.WorkflowRegistrar;
import io.temporal.worker.Worker;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Registers the run and the subagent on the {@code agent-runs} worker (replacing the skeleton's stub), with the
 * local activity that hands them their {@link RunSettings}.
 */
@Component
public class RunWorkflows implements WorkflowRegistrar {

    private final RunSettings settings;

    @Autowired
    public RunWorkflows(AgentProperties properties) {
        this(RunSettings.from(properties));
    }

    public RunWorkflows(RunSettings settings) {
        this.settings = settings;
    }

    @Override
    public void registerOn(Worker agentRuns) {
        agentRuns.registerWorkflowImplementationTypes(AgentRunWorkflowImpl.class, InvestigateWorkflowImpl.class);
        agentRuns.registerActivitiesImplementations(new SettingsSource(settings));
    }

    private record SettingsSource(RunSettings settings) implements RunSettings.Source {
    }
}
