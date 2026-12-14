package com.agenticsystemdesign.incidentinvestigationagent.investigation;

import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.LeadAssignment;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.LeadResult;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.StepDecision;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.StepRequest;
import com.agenticsystemdesign.incidentinvestigationagent.temporal.ActivityStubs;
import com.agenticsystemdesign.incidentinvestigationagent.tools.AuthorKind;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolContext;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolOutcome;
import com.agenticsystemdesign.incidentinvestigationagent.world.Realm;
import java.util.ArrayList;
import java.util.List;

/**
 * A subagent working one lead: its own context (the question, the service, the window, the evidence the lead
 * passed, its own transcript), the read tools, {@code record_finding} and {@code report_lead}, at most
 * {@code max-sub-steps} model calls. Its calls charge the investigation's one budget row (the gateway's). It ends
 * with a statement, a status and evidence ids; a reply in plain text is taken as UNRESOLVED with that text.
 */
public class LeadWorkflowImpl implements LeadWorkflow {

    private static final String REPAIR = "Harness: your last reply couldn't be used. Call a tool with valid JSON "
            + "arguments, or report_lead.";

    private final InvestigationActivities records = ActivityStubs.records(InvestigationActivities.class);
    private final InvestigationActivities model = ActivityStubs.slow(InvestigationActivities.class);

    @Override
    public LeadResult run(LeadAssignment lead) {
        String inv = lead.investigationId();
        String author = lead.author();
        var limits = lead.limits();
        records.openLead(lead);
        var ctx = new ToolContext(inv, author, AuthorKind.SUBAGENT, new Realm(lead.realm(), lead.asOf()),
                lead.alertAt());
        List<String> notes = new ArrayList<>();
        int repairs = 0;
        for (int step = 1; step <= limits.maxSubSteps(); step++) {
            StepDecision d = model.step(new StepRequest(inv, author, AuthorKind.SUBAGENT, step, notes));
            notes = new ArrayList<>();
            switch (d.stop()) {
                case BUDGET, CONTEXT, MODEL_DOWN -> {
                    return unresolved(lead, "stopped before an answer: " + d.error());
                }
                case MALFORMED, EMPTY -> {
                    if (++repairs > limits.repairLimit()) {
                        return unresolved(lead, "the subagent's calls kept failing");
                    }
                    notes.add(REPAIR);
                    continue;
                }
                default -> { }
            }
            if (d.calls().isEmpty()) {
                return unresolved(lead, d.text());
            }
            LeadResult[] reported = new LeadResult[1];
            List<ToolOutcome> outcomes = TurnCalls.run(d.calls(), ctx, model, call -> {
                if (ControlTools.RECORD_FINDING.equals(call.name())) {
                    return records.recordFinding(inv, author, call);
                }
                var report = records.reportLead(lead, call);
                reported[0] = report.result();
                return report.outcome();
            });
            records.appendResults(inv, author, step, outcomes);
            if (reported[0] != null) {
                return reported[0];
            }
            int invalid = TurnCalls.invalid(outcomes);
            repairs = invalid == 0 ? 0 : repairs + invalid;
            if (repairs > limits.repairLimit()) {
                return unresolved(lead, "the subagent's calls kept failing");
            }
        }
        return unresolved(lead, "ran out of steps before an answer");
    }

    private LeadResult unresolved(LeadAssignment lead, String statement) {
        records.closeLead(lead, statement);
        return new LeadResult(lead.leadNo(), "UNRESOLVED", statement, List.of());
    }
}
