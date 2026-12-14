package com.agenticsystemdesign.incidentinvestigationagent.investigation;

import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.LeadAssignment;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.LeadResult;
import java.util.List;

/** Placeholder (WP0): reports every lead UNRESOLVED without a model call. WP-B replaces it with the subagent loop. */
public class LeadWorkflowImpl implements LeadWorkflow {

    @Override
    public LeadResult run(LeadAssignment lead) {
        return new LeadResult(lead.leadNo(), "UNRESOLVED", "not investigated (placeholder)", List.of());
    }
}
