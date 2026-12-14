package com.agenticsystemdesign.incidentinvestigationagent.verify;

import com.agenticsystemdesign.incidentinvestigationagent.gateway.ToolCall;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.StepDecision;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.StepRequest;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolOutcome;
import io.temporal.activity.ActivityInterface;

/**
 * The verifier, apart from the lead: a pure timeline check first, then a model from a clean context. Guarantees: a
 * change that went out after the errors began is never reported as the cause; every verdict is saved with its
 * evidence (foreign keys), and only a SUPPORTED verdict lets the report say LIKELY.
 */
@ActivityInterface(namePrefix = "Verify")
public interface VerifyActivities {

    /** {@code give_verdict}: the result for the model, and the saved verdict once the call is valid (else null). */
    record Judged(ToolOutcome outcome, Verdict verdict) { }

    /** The timeline check's verdict (saved, with the measured onset as harness evidence), or null if it can't tell. */
    Verdict timeline(String investigationId, int proposalSeq);

    /** The verifier's opening turn (the proposal and its cited evidence); returns its author, one per proposal. */
    String openVerifier(String investigationId, int proposalSeq);

    /** One model call of the verifier's loop. */
    StepDecision verifierStep(StepRequest request);

    /** {@code give_verdict}: saves the model's verdict on the proposal. */
    Judged giveVerdict(String investigationId, int proposalSeq, ToolCall call);

    /** The verifier ended without a verdict (plain text, limits): saved as UNRESOLVED with the reason. */
    Verdict noVerdict(String investigationId, int proposalSeq, String reason);
}
