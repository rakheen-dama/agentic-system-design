package com.agenticsystemdesign.incidentinvestigationagent.investigation;

import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.Outcome;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.StepDecision;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.StepRequest;
import com.agenticsystemdesign.incidentinvestigationagent.notify.NotifyActivities;
import com.agenticsystemdesign.incidentinvestigationagent.notify.ReportInput;
import com.agenticsystemdesign.incidentinvestigationagent.notify.ReportLabel;
import com.agenticsystemdesign.incidentinvestigationagent.temporal.ActivityStubs;
import com.agenticsystemdesign.incidentinvestigationagent.tools.AuthorKind;
import java.util.ArrayList;
import java.util.List;

/**
 * Placeholder (WP0): prepare, one lead step, an UNRESOLVED report, REPORTED. Enough for an investigation to start
 * and finish end to end. WP-B replaces it with the lead loop, delegation, limits and verification.
 */
public class InvestigationWorkflowImpl implements InvestigationWorkflow {

    private final InvestigationActivities records = ActivityStubs.records(InvestigationActivities.class);
    private final InvestigationActivities model = ActivityStubs.slow(InvestigationActivities.class);
    private final NotifyActivities notify = ActivityStubs.records(NotifyActivities.class);
    private final List<String> attached = new ArrayList<>();
    private String phase = "STARTING";
    private int step;

    @Override
    public Outcome run(String investigationId) {
        records.prepare(investigationId);
        phase = "INVESTIGATING";
        step = 1;
        StepDecision first = model.step(new StepRequest(investigationId, "lead", AuthorKind.LEAD, step, List.of()));
        String text = first.text().isBlank() ? "No cause found (placeholder workflow)." : first.text();
        notify.finalReport(investigationId, new ReportInput(ReportLabel.UNRESOLVED, null, null, text));
        records.finish(investigationId, InvestigationStatus.REPORTED);
        phase = "REPORTED";
        return new Outcome(InvestigationStatus.REPORTED, ReportLabel.UNRESOLVED.name());
    }

    @Override
    public void alertAttached(String alertId) {
        attached.add(alertId);
    }

    @Override
    public Status status() {
        return new Status(phase, step, 0, 1 + attached.size());
    }
}
