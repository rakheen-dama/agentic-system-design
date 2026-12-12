package com.agenticsystemdesign.agentsandharnesses.skeleton;

import com.agenticsystemdesign.agentsandharnesses.contracts.AgentRunWorkflow;
import com.agenticsystemdesign.agentsandharnesses.contracts.Decision;
import com.agenticsystemdesign.agentsandharnesses.contracts.Findings;
import com.agenticsystemdesign.agentsandharnesses.contracts.RecordActivities;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunOutcome;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunView;
import com.agenticsystemdesign.agentsandharnesses.contracts.TaskRecord;
import com.agenticsystemdesign.agentsandharnesses.contracts.TaskSpec;
import com.agenticsystemdesign.agentsandharnesses.contracts.WorkspaceRef;
import io.temporal.activity.ActivityOptions;
import io.temporal.workflow.Workflow;
import java.time.Duration;
import java.util.List;

/** Records the task and an outcome, and completes: proves the queues, the converter and the activities are wired. */
public class StubAgentRunWorkflow implements AgentRunWorkflow {

    private final RecordActivities records = Workflow.newActivityStub(RecordActivities.class,
            ActivityOptions.newBuilder().setStartToCloseTimeout(Duration.ofSeconds(10)).build());

    private RunView view;

    @Override
    public RunOutcome run(TaskSpec spec) {
        String runId = Workflow.getInfo().getWorkflowId();
        var workspace = new WorkspaceRef(runId, spec.baseRevision(), 0);
        view = new RunView(runId, RunView.Phase.RUNNING, 0, 0, 0, spec.scope(), workspace, null, null);
        records.recordTask(new TaskRecord(runId, spec.issueId(), null, false));
        var outcome = new RunOutcome(RunOutcome.Status.INCOMPLETE, "skeleton: no agent loop yet",
                new Findings(List.of(), "", null), 0, 0);
        records.saveOutcome(runId, spec, outcome);
        view = new RunView(runId, RunView.Phase.FINISHED, 0, 0, 0, spec.scope(), workspace, null, outcome);
        return outcome;
    }

    @Override
    public String decide(Decision decision) {
        throw new IllegalStateException("unreachable: the validator refuses every decision");
    }

    @Override
    public void validateDecide(Decision decision) {
        throw new IllegalStateException("no proposal is pending");
    }

    @Override
    public RunView view() {
        return view;
    }
}
