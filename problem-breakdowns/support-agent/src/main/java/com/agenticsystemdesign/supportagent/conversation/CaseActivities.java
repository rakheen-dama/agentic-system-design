package com.agenticsystemdesign.supportagent.conversation;

import com.agenticsystemdesign.supportagent.cases.Owner;
import com.agenticsystemdesign.supportagent.conversation.CaseWorkflow.ActionUpdate;
import com.agenticsystemdesign.supportagent.conversation.CaseWorkflow.ConfirmCommand;
import com.agenticsystemdesign.supportagent.conversation.CaseWorkflow.RepDecision;
import io.temporal.activity.ActivityInterface;
import java.util.List;

/**
 * Everything the case workflow does outside itself. One interface; {@code CaseActivitiesImpl} (WP2) delegates to the
 * ports. Every method is safe to retry: appends are idempotent by dedupe key, a step that already saved its output
 * returns it instead of running again (the lesson's "resume from the last saved step"), and action submission is
 * idempotent by the action id.
 */
@ActivityInterface
public interface CaseActivities {

    /** The case's row: customer, owner and rep, so a fresh or continued workflow starts from what was committed. */
    CaseSnapshot load(String caseId);

    /** Appends one event (idempotent by its dedupe key); returns its seq. */
    long append(NewEvent event);

    /** Writes the owner projection and an {@code owner.changed} event, plus a harness notice if {@code noticeCode}. */
    void setOwner(String caseId, Owner owner, String repId, String noticeCode);

    /** Picks the turn's route: the router model, overridden by rules (open actions force STRONG). */
    RouteDecision route(TurnRef turn);

    /** Folds the oldest block of history into the state record when the history is past {@code compact-at}. */
    CompactResult compact(TurnRef turn);

    /**
     * One model call of an AI turn: assembles the context from saved events and live data, streams the reply to the
     * case's live stream, saves the output (agent message or tool requests). If this step's output is already saved,
     * returns it without calling the model.
     */
    AgentStep agentStep(AgentStepRequest request);

    /** Runs one allowed tool call and saves its result (or returns the result already saved for this call id). */
    ToolOutcome runTool(ToolInvocation invocation);

    /** Stores the evidence (EvidenceStore, idempotent by its id) and appends {@code evidence.filed}; returns its seq. */
    long fileEvidence(String caseId, CaseWorkflow.EvidenceCommand command);

    /** @param repOwnsCase the workflow's owner at the time: a confirmation then waits for the rep's approval */
    ActionUpdate confirm(String caseId, ConfirmCommand command, boolean repOwnsCase);

    ActionUpdate repDecide(String caseId, RepDecision decision);

    /** A rep took the case: a confirmed refund not yet sent now waits for their approval (Resolution's status). */
    ActionUpdate holdForRep(String caseId, String actionId);

    /** The harness gave up submitting: the action goes to REVIEW (a person checks commerce first). */
    ActionUpdate review(String caseId, String actionId, String detail);

    /** Submits a SUBMITTING action (idempotent by its key) and records the result as an {@code action.updated} event. */
    ActionUpdate submit(String caseId, String actionId);

    /** Asks commerce about a PENDING action; records any change. */
    ActionUpdate refresh(String caseId, String actionId);

    /** The support platform assigns the rep; owner REP. */
    void assignRep(String caseId, String repId);

    /** The rep releases the case; ticket released, owner AI. */
    void releaseRep(String caseId, String repId);

    // ── Payloads ────────────────────────────────────────────────────────────────────────────────────────────────

    /**
     * @param limits the harness's limits ({@code agent.case.*}), read by the activity so the workflow never reads
     *               config: they are in its history, and a config change reaches a case at its next run
     */
    record CaseSnapshot(String caseId, String customerId, Owner owner, String repId, Limits limits) { }

    /** {@code agent.case.*}, as workflow state. */
    record Limits(int maxSteps, long turnTimeoutMillis, int repairLimit, int repeatNudgeAt, int repeatStopAt,
                  int stalledTurns, int continueAsNewAfter) { }

    /** An event to append; {@code type} is the wire name, {@code payloadJson} a JSON object. */
    record NewEvent(String caseId, String type, String author, String dedupeKey, String payloadJson) { }

    record TurnRef(String caseId, String customerId, int turn) { }

    record RouteDecision(Route route, String reason, boolean forcedByRule) { }

    record CompactResult(boolean compacted, long throughSeq) { }

    /**
     * @param offeredTools the tool names ToolGate allows this step (deny by default)
     * @param harnessNotes instructions from the harness for this step only (a nudge, "the limit is near"), appended
     *                     after the history so the cached prefix stays intact
     */
    record AgentStepRequest(String caseId, String customerId, int turn, int step, Route route, Owner owner,
                            List<String> offeredTools, List<String> harnessNotes) { }

    /**
     * @param text              the reply text (empty when the model only asked for tools)
     * @param calls             the tool calls, in order
     * @param malformedToolCall the provider couldn't parse the model's tool call ({@code error} says why)
     * @param stop              why the step ended: OK, BUDGET (the case's money is spent), OVERFLOW (the context doesn't
     *                          fit), MODEL_DOWN (the provider kept failing), EMPTY (no reply and no tool call: the
     *                          model is told, like a malformed call), REP (a rep owns the case: nothing was saved)
     */
    record AgentStep(String text, List<RequestedCall> calls, boolean malformedToolCall, String error, String stop) { }

    /** @param argumentsJson as the model wrote it; {@code parsed} false when it isn't a JSON object */
    record RequestedCall(String callId, String name, String argumentsJson, boolean parsed) { }

    record ToolInvocation(String caseId, String customerId, int turn, int step, String callId, String tool,
                          String argumentsJson) { }

    /**
     * @param status      OK | ERROR (the call failed; the model may fix it) | REFUSED (not allowed)
     * @param content     what the model is told (JSON)
     * @param caseChanged whether the call changed the case (a check, an action, a handoff): progress, for the guard
     * @param ownerAfter  the owner after the call (handoff: QUEUED), or null if unchanged
     */
    record ToolOutcome(String status, String content, boolean caseChanged, Owner ownerAfter) { }
}
