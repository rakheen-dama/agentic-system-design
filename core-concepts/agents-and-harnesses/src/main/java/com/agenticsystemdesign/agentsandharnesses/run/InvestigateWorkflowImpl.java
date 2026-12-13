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
 * The subagent: a child workflow that answers one question with read-only tools, within the limits its parent gave
 * it (its own turn cap, a slice of the parent's budget, the parent's remaining active time). It returns findings,
 * capped in size, and what it spent, never files: its scope is narrowed again here to read-only tools with no
 * destination, whatever the parent passed, and it reads the parent's workspace without being able to change it.
 * Closed with its parent (ParentClosePolicy TERMINATE).
 */
public class InvestigateWorkflowImpl implements InvestigateWorkflow {

    private final RecordActivities records = Workflow.newActivityStub(RecordActivities.class,
            ActivityPolicies.records());

    @Override
    public Findings investigate(InvestigateSpec spec) {
        String runId = Workflow.getInfo().getWorkflowId();
        var clock = new ActiveClock(spec.limits(), CancellationScope.current());
        var loop = new AgentLoop(runId, spec.issueId(), ToolPolicy.forSubagent(spec.scope()), spec.limits(),
                spec.workspace(), true);

        records.recordTask(new TaskRecord(runId, spec.issueId(), spec.question(), true));
        if (clock.runActive(() -> loop.run(clock)).isEmpty()) {
            loop.stoppedAtHardDeadline();
        }
        return RunLimits.capFindings(loop.notes(), loop.lastText(), spec.findingsMaxChars(), loop.spentUsd(),
                loop.reservedUsd());
    }
}
