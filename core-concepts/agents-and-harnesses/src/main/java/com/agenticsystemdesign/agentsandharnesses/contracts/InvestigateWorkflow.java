package com.agenticsystemdesign.agentsandharnesses.contracts;

import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;

/**
 * The subagent: a child workflow of a run, with read-only tools, a few turns, a slice of the parent's budget and
 * time. It returns findings, never files. Closed with its parent (ParentClosePolicy TERMINATE).
 */
@WorkflowInterface
public interface InvestigateWorkflow {

    @WorkflowMethod
    Findings investigate(InvestigateSpec spec);
}
