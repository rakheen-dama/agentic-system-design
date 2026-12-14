package com.agenticsystemdesign.incidentinvestigationagent.investigation;

import com.agenticsystemdesign.incidentinvestigationagent.gateway.ToolCall;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.Delegation;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.LeadAssignment;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.LeadReport;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.Preparation;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.Recorded;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.StepDecision;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.StepRequest;
import com.agenticsystemdesign.incidentinvestigationagent.notify.ReportInput;
import com.agenticsystemdesign.incidentinvestigationagent.notify.ReportLabel;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolContext;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolOutcome;
import com.agenticsystemdesign.incidentinvestigationagent.verify.Verdict;
import io.temporal.activity.ActivityInterface;
import java.util.List;

/**
 * Everything the investigation and lead workflows do outside themselves. Every method is safe to retry: a model
 * step finds its saved reply (or reuses its reservation key), turns are appended once per key, evidence is
 * append-only, records are keyed by seq. Model and tool calls heartbeat, so a dead worker is noticed in seconds.
 */
@ActivityInterface(namePrefix = "Investigation")
public interface InvestigationActivities {

    /** Reads the investigation and the limits; marks it INVESTIGATING. */
    Preparation prepare(String investigationId);

    /** The lead's opening turn: the alert and the head start (each lookup saved as evidence by the harness). */
    void headStart(String investigationId);

    /** A subagent's opening turn: its question, service, window and the evidence the lead passed. */
    void openLead(LeadAssignment lead);

    /** One model call for one author: assemble the context, call the gateway, save the reply before any tool runs. */
    StepDecision step(StepRequest request);

    /** One read-only tool call through the gated runner; its result is saved as evidence. */
    ToolOutcome runTool(ToolContext ctx, ToolCall call);

    /** A turn's tool results, in call order, as the author's next turns. */
    void appendResults(String investigationId, String author, int step, List<ToolOutcome> outcomes);

    /** {@code record_finding}: a typed finding citing this investigation's evidence. */
    ToolOutcome recordFinding(String investigationId, String author, ToolCall call);

    /** {@code delegate_leads}: saves the leads (numbered from {@code firstLeadNo}) or says why not. */
    Delegation assignLeads(Preparation prep, int round, int firstLeadNo, ToolCall call);

    /** {@code report_lead}: the subagent's result, saved once. */
    LeadReport reportLead(LeadAssignment lead, ToolCall call);

    /** A lead that ended without {@code report_lead} (plain text, limits): UNRESOLVED with what it said. */
    void closeLead(LeadAssignment lead, String statement);

    /** {@code conclude}: the lead's structured cause, saved as a proposal (seq 0 when the call was INVALID). */
    Recorded conclude(String investigationId, String author, ToolCall call);

    /** The report's text for a label: the proposal and its verdict if any, then the working summary. */
    ReportInput report(String investigationId, ReportLabel label, Integer proposalSeq, Verdict verdict, String why);

    /** VERIFYING while a proposal is checked, INVESTIGATING again after. */
    void setStatus(String investigationId, InvestigationStatus status);

    /** The hard limit: the budget row refuses every further call. */
    void closeBudget(String investigationId, String reason);

    /** The final status and finished_at. */
    void finish(String investigationId, InvestigationStatus status);
}
