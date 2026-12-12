package com.agenticsystemdesign.agentsandharnesses.temporal;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.contracts.AdmissionActivities;
import com.agenticsystemdesign.agentsandharnesses.contracts.ChangeActivities;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelActivities;
import com.agenticsystemdesign.agentsandharnesses.contracts.RecordActivities;
import com.agenticsystemdesign.agentsandharnesses.contracts.TaskQueues;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolActivities;
import com.agenticsystemdesign.agentsandharnesses.contracts.VerifyActivities;
import io.temporal.worker.Worker;
import io.temporal.worker.WorkerOptions;
import java.util.function.BiFunction;
import org.springframework.stereotype.Component;

/**
 * What runs on which task queue, in one place. Each activity interface resolves to one Spring bean: the skeleton's
 * no-op ({@code @Fallback}) until a package provides the real one. The same topology is registered on the app's
 * {@code WorkerFactory} and on the tests' {@code TestWorkflowEnvironment}.
 */
@Component
public class WorkerTopology {

    private final WorkflowRegistrar workflows;
    private final ModelActivities model;
    private final ToolActivities tools;
    private final ChangeActivities changes;
    private final AdmissionActivities admission;
    private final RecordActivities records;
    private final VerifyActivities verifier;
    private final double modelCallsPerSecond;

    WorkerTopology(WorkflowRegistrar workflows, ModelActivities model, ToolActivities tools, ChangeActivities changes,
                   AdmissionActivities admission, RecordActivities records, VerifyActivities verifier,
                   AgentProperties properties) {
        this.workflows = workflows;
        this.model = model;
        this.tools = tools;
        this.changes = changes;
        this.admission = admission;
        this.records = records;
        this.verifier = verifier;
        this.modelCallsPerSecond = properties.temporal().modelCallsPerSecond();
    }

    /**
     * Creates one worker per task queue with {@code newWorker} and registers what each serves.
     *
     * @param newWorker {@code WorkerFactory::newWorker} in the app, {@code TestWorkflowEnvironment::newWorker} in tests
     */
    public void registerOn(BiFunction<String, WorkerOptions, Worker> newWorker) {
        Worker runs = newWorker.apply(TaskQueues.AGENT_RUNS, WorkerOptions.getDefaultInstance());
        workflows.registerOn(runs);
        runs.registerActivitiesImplementations(tools, changes, admission, records);

        // Enforced by the server for the whole queue, across every worker: calls beyond the rate wait in the queue.
        Worker modelCalls = newWorker.apply(TaskQueues.MODEL_CALLS, WorkerOptions.newBuilder()
                .setMaxTaskQueueActivitiesPerSecond(modelCallsPerSecond)
                .build());
        modelCalls.registerActivitiesImplementations(model);

        // Its own worker: production moves it to its own service with its own credentials.
        Worker verification = newWorker.apply(TaskQueues.VERIFICATION, WorkerOptions.getDefaultInstance());
        verification.registerActivitiesImplementations(verifier);
    }
}
