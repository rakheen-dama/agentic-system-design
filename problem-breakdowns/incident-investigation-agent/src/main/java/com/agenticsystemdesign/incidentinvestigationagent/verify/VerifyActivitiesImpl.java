package com.agenticsystemdesign.incidentinvestigationagent.verify;

import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.StepDecision;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.StepRequest;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.Stop;
import java.util.List;
import org.springframework.stereotype.Component;

/** Placeholder (WP0): the timeline never decides, the verifier never answers. WP-B replaces it. */
@Component
public class VerifyActivitiesImpl implements VerifyActivities {

    @Override
    public Verdict timeline(String investigationId, int proposalSeq) {
        return null;
    }

    @Override
    public StepDecision verifierStep(StepRequest request) {
        return new StepDecision("", List.of(), Stop.EMPTY, "verifier not built yet");
    }
}
