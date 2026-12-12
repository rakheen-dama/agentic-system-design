package com.agenticsystemdesign.agentsandharnesses.run;

import com.agenticsystemdesign.agentsandharnesses.contracts.Findings;
import com.agenticsystemdesign.agentsandharnesses.contracts.InvestigateSpec;
import com.agenticsystemdesign.agentsandharnesses.contracts.InvestigateWorkflow;
import com.agenticsystemdesign.agentsandharnesses.contracts.RecordActivities;
import com.agenticsystemdesign.agentsandharnesses.contracts.TaskRecord;
import com.agenticsystemdesign.agentsandharnesses.policy.ToolPolicy;
import io.temporal.workflow.CancellationScope;
import io.temporal.workflow.Workflow;

/**
 * The subagent: a child workflow that answers one question with read-only tools, within its own turn cap, its slice
 * of the parent's budget and the parent's remaining active time. It returns findings, capped in size, never files:
 * its scope is narrowed again here to read-only tools with no destination, whatever the parent passed, and it reads
 * the parent's workspace without being able to change it. Closed with its parent (ParentClosePolicy TERMINATE).
 */
public class InvestigateWorkflowImpl implements InvestigateWorkflow {

    private final RunSettings.Source settingsSource = Workflow.newLocalActivityStub(RunSettings.Source.class,
            ActivityPolicies.settings());
    private final RecordActivities records = Workflow.newActivityStub(RecordActivities.class,
            ActivityPolicies.records());

    @Override
    public Findings investigate(InvestigateSpec spec) {
        String runId = Workflow.getInfo().getWorkflowId();
        RunSettings settings = settingsSource.settings();
        RunLimits limits = RunLimits.forSubagent(spec);
        var clock = new ActiveClock(limits.limits(), CancellationScope.current());
        var loop = new AgentLoop(runId, spec.issueId(), ToolPolicy.forSubagent(spec.scope()), limits, settings,
                spec.workspace(), true);

        records.recordTask(new TaskRecord(runId, spec.issueId(), spec.question(), true));
        if (clock.runActive(() -> loop.run(clock)).isEmpty()) {
            loop.stoppedAtHardDeadline();
        }
        return RunLimits.capFindings(loop.notes(), loop.lastText(), spec.findingsMaxChars());
    }
}
