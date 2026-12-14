package com.agenticsystemdesign.incidentinvestigationagent.investigation;

import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.LeadAssignment;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.LeadResult;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;

/**
 * A subagent working one lead in its own context, as a child workflow ({@code <inv>-r<round>-l<n>}). Guarantee: it
 * charges the investigation's one budget and returns a statement with evidence ids, never its transcript.
 */
@WorkflowInterface
public interface LeadWorkflow {

    static String id(LeadAssignment lead) {
        return lead.author();
    }

    @WorkflowMethod
    LeadResult run(LeadAssignment lead);
}
