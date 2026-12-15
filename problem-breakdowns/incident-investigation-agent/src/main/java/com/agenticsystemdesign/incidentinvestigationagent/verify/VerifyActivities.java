package com.agenticsystemdesign.incidentinvestigationagent.verify;

import com.agenticsystemdesign.incidentinvestigationagent.gateway.ToolCall;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolOutcome;
import io.temporal.activity.ActivityInterface;

/**
 * The verifier, apart from the lead: a pure timeline check first, then a model from a clean context. Guarantees: a
 * change that went out more than a minute after the measured onset, or isn't in the change history, is never reported
 * as the cause; every verdict is saved with its
 * evidence (foreign keys), one per check; only the model's SUPPORTED, with a timeline that passed when a change is
 * named, lets the report say LIKELY.
 */
@ActivityInterface(namePrefix = "Verify")
public interface VerifyActivities {

    /** {@code give_verdict}: the result for the model, and the saved verdict once the call is valid (else null). */
    record Judged(ToolOutcome outcome, Verdict verdict) { }

    /**
     * The timeline check's verdict, saved with the measured onset as harness evidence: SUPPORTED, CONTRADICTED, or
     * UNRESOLVED with the reason it couldn't tell. Null when the proposal names no change.
     */
    Verdict timeline(String investigationId, int proposalSeq);

    /** The verifier's opening turn (the proposal and its cited evidence); returns its author, one per proposal. */
    String openVerifier(String investigationId, int proposalSeq);

    /** {@code give_verdict}: saves the model's verdict on the proposal. */
    Judged giveVerdict(String investigationId, int proposalSeq, ToolCall call);

    /** The verifier ended without a verdict (plain text, limits): saved as UNRESOLVED with the reason. */
    Verdict noVerdict(String investigationId, int proposalSeq, String reason);
}
