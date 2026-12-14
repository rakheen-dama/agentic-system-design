package com.agenticsystemdesign.incidentinvestigationagent.verify;

import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.StepDecision;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.StepRequest;
import io.temporal.activity.ActivityInterface;

/**
 * The verifier, apart from the lead: a pure timeline check first, then a model from a clean context. Guarantee
 * (WP-B): a change that went out after the errors began is never reported as the cause; only a SUPPORTED verdict
 * lets the report say LIKELY.
 */
@ActivityInterface(namePrefix = "Verify")
public interface VerifyActivities {

    /** The timeline check's verdict (saved), or null when the timeline doesn't decide. */
    Verdict timeline(String investigationId, int proposalSeq);

    /** One model call of the verifier's loop (author {@code verifier}). */
    StepDecision verifierStep(StepRequest request);
}
