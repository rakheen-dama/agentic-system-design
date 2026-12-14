package com.agenticsystemdesign.incidentinvestigationagent.investigation;

import com.agenticsystemdesign.incidentinvestigationagent.gateway.ToolCall;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.Preparation;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.ProposalDraft;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.StepDecision;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.StepRequest;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolContext;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolOutcome;
import io.temporal.activity.ActivityInterface;

/**
 * Everything the investigation and lead workflows do outside themselves. Every method is safe to retry: a model
 * step reuses its reservation key, evidence is append-only, records are keyed by seq. Model and tool calls
 * heartbeat, so a dead worker is noticed in seconds.
 */
@ActivityInterface(namePrefix = "Investigation")
public interface InvestigationActivities {

    /** Reads the investigation and the limits; marks it INVESTIGATING. */
    Preparation prepare(String investigationId);

    /** One model call for one author: assemble the context, call the gateway, save the reply before any tool runs. */
    StepDecision step(StepRequest request);

    /** One read-only tool call; its result is saved as evidence. */
    ToolOutcome runTool(ToolContext ctx, ToolCall call);

    /** Saves the lead's conclusion; returns its seq. Every cited evidence id must be this investigation's. */
    int saveProposal(ProposalDraft proposal);

    /** The hard limit: the budget row refuses every further call. */
    void closeBudget(String investigationId);

    /** The final status and finished_at. */
    void finish(String investigationId, InvestigationStatus status);
}
