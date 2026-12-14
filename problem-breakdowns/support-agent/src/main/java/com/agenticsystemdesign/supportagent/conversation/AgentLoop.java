package com.agenticsystemdesign.supportagent.conversation;

import com.agenticsystemdesign.supportagent.cases.Owner;
import com.agenticsystemdesign.supportagent.conversation.CaseActivities.AgentStep;
import com.agenticsystemdesign.supportagent.conversation.CaseActivities.AgentStepRequest;
import com.agenticsystemdesign.supportagent.conversation.CaseActivities.Limits;
import com.agenticsystemdesign.supportagent.conversation.CaseActivities.NewEvent;
import com.agenticsystemdesign.supportagent.conversation.CaseActivities.RequestedCall;
import com.agenticsystemdesign.supportagent.conversation.CaseActivities.ToolInvocation;
import com.agenticsystemdesign.supportagent.conversation.CaseActivities.ToolOutcome;
import com.agenticsystemdesign.supportagent.conversation.CaseActivities.TurnRef;
import com.agenticsystemdesign.supportagent.conversation.ProgressGuard.Signal;
import io.temporal.workflow.Workflow;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.json.JsonMapper;

/**
 * The agent loop: one AI turn, in workflow code. Route, compact, then up to {@code maxSteps} model calls; each call
 * either replies (the turn is done) or asks for tools, which run one by one through the {@link ToolGate}. Every step
 * boundary checks who owns the case, so a rep's claim stops the turn there.
 *
 * <p>The harness stops a turn that goes nowhere and hands the case to a person, through the same {@code handoff} tool
 * the model can call (a ticket, owner QUEUED, a notice written by the harness): step limit, active time, spend,
 * context overflow, the model being down, failed calls in a row ({@code repairLimit}), and the same call repeated
 * ({@link ProgressGuard}). A garbled call goes back to the model as an error result or a note, so it can fix it.
 *
 * <p>Deterministic: only activities, workflow time and pure classes.
 */
final class AgentLoop {

    /** What the loop needs from the workflow: who owns the case, and that a tool changed it. */
    interface CaseState {
        Owner owner();

        void ownerChangedByTool(Owner after);

        void toolRunning(boolean running);
    }

    record TurnResult(String outcome, int steps, Route route, boolean progressed) { }

    static final String REPLIED = "REPLIED";
    static final String REP_TOOK_OVER = "REP_TOOK_OVER";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final String caseId;
    private final String customerId;
    private final Limits limits;
    private final CaseActivities records;
    private final CaseActivities model;
    private final CaseState state;

    AgentLoop(String caseId, String customerId, Limits limits, CaseActivities records, CaseActivities model,
              CaseState state) {
        this.caseId = caseId;
        this.customerId = customerId;
        this.limits = limits;
        this.records = records;
        this.model = model;
        this.state = state;
    }

    TurnResult run(int turn, List<String> carriedNotes) {
        long started = Workflow.currentTimeMillis();
        Route route = model.route(new TurnRef(caseId, customerId, turn)).route();
        model.compact(new TurnRef(caseId, customerId, turn));
        ProgressGuard guard = new ProgressGuard(limits.repeatNudgeAt(), limits.repeatStopAt(), limits.repairLimit());
        List<String> notes = new ArrayList<>(carriedNotes);
        boolean progressed = false;

        for (int step = 1; step <= limits.maxSteps(); step++) {
            if (state.owner() == Owner.REP) {
                return new TurnResult(REP_TOOK_OVER, step - 1, route, progressed);
            }
            if (Workflow.currentTimeMillis() - started > limits.turnTimeoutMillis()) {
                return handOff(turn, step, route, "TIME_LIMIT");
            }
            List<String> offered = ToolGate.offered(route, state.owner());
            AgentStep out = model.agentStep(new AgentStepRequest(caseId, customerId, turn, step, route,
                    state.owner(), offered, notes));
            notes = new ArrayList<>();

            switch (out.stop()) {
                case "REP" -> {
                    return new TurnResult(REP_TOOK_OVER, step, route, progressed);
                }
                case "BUDGET", "OVERFLOW", "MODEL_DOWN" -> {
                    return handOff(turn, step, route, out.stop());
                }
                default -> { }
            }
            if (out.malformedToolCall() || "EMPTY".equals(out.stop())) {
                notes.add(out.malformedToolCall() ? Prompts.malformedCall(out.error()) : Prompts.EMPTY_REPLY);
                if (guard.failed()) {
                    return handOff(turn, step, route, "REPAIR_LIMIT");
                }
                continue;
            }
            if (out.calls().isEmpty()) {
                return new TurnResult(REPLIED, step, route, progressed); // the reply is saved: the turn is done
            }

            List<RequestedCall> calls = out.calls();
            for (int i = 0; i < calls.size(); i++) {
                RequestedCall call = calls.get(i);
                if (state.owner() == Owner.REP) {
                    refuse(turn, step, calls.subList(i, calls.size()), Prompts.TAKEN_OVER);
                    return new TurnResult(REP_TOOK_OVER, step, route, progressed);
                }
                Signal repeat = guard.call(call.name(), call.argumentsJson());
                if (repeat == Signal.STOP) {
                    refuse(turn, step, calls.subList(i, calls.size()), Prompts.repeatedStop(limits.repeatStopAt()));
                    return handOff(turn, step, route, "REPEATING");
                }
                // Per call, not per step: a handoff earlier in this step makes the case QUEUED (read-only) at once.
                ToolGate.Verdict verdict = ToolGate.check(call, ToolGate.offered(route, state.owner()));
                boolean ok;
                if (verdict.allowed()) {
                    ToolOutcome outcome = runTool(new ToolInvocation(caseId, customerId, turn, step, call.callId(),
                            call.name(), call.argumentsJson()));
                    ok = ToolGate.OK.equals(outcome.status());
                    progressed |= outcome.caseChanged();
                } else {
                    appendResult(turn, step, call.callId(), call.name(), verdict.status(), verdict.reason());
                    ok = false;
                }
                if (ok) {
                    guard.succeeded();
                } else if (guard.failed()) {
                    refuse(turn, step, calls.subList(i + 1, calls.size()), "Not run: the turn was stopped.");
                    return handOff(turn, step, route, "REPAIR_LIMIT");
                }
                if (repeat == Signal.NUDGE) {
                    notes.add(Prompts.repeatNudge(call.name()));
                }
            }
        }
        return handOff(turn, limits.maxSteps(), route, "STEP_LIMIT");
    }

    /**
     * The harness hands the case to a person: the {@code handoff} tool, run like any other call, with a reason and a
     * summary the harness writes. The model's own handoff and this one leave the same trail.
     */
    private TurnResult handOff(int turn, int step, Route route, String outcome) {
        if (state.owner() == Owner.REP) {
            return new TurnResult(REP_TOOK_OVER, step, route, true); // a person has the case already: nothing to queue
        }
        runTool(harnessHandoff(caseId, customerId, turn, step, "harness-handoff", "CANNOT_RESOLVE",
                Prompts.harnessStop(outcome)));
        return new TurnResult(outcome, step, route, true);
    }

    private ToolOutcome runTool(ToolInvocation invocation) {
        state.toolRunning(true);
        try {
            ToolOutcome outcome = model.runTool(invocation);
            if (outcome.ownerAfter() != null) {
                state.ownerChangedByTool(outcome.ownerAfter());
            }
            return outcome;
        } finally {
            state.toolRunning(false);
        }
    }

    /** Calls that won't run still get a result, so every saved tool call has one (providers require it). */
    private void refuse(int turn, int step, List<RequestedCall> calls, String reason) {
        for (RequestedCall call : calls) {
            appendResult(turn, step, call.callId(), call.name(), ToolGate.REFUSED, reason);
        }
    }

    private void appendResult(int turn, int step, String callId, String tool, String status, String reason) {
        records.append(new NewEvent(caseId, "tool.result", "harness",
                "t%d/s%d/call/%s/result".formatted(turn, step, callId),
                json("turn", turn, "step", step, "call_id", callId, "tool", tool, "status", status,
                        "content", json("error", reason), "case_changed", false)));
    }

    /** A handoff the harness decides (a stopped turn, a refund that needs a rep, a submission that failed). */
    static ToolInvocation harnessHandoff(String caseId, String customerId, int turn, int step, String callId,
                                         String reason, String summary) {
        return new ToolInvocation(caseId, customerId, turn, step, callId, Tools.HANDOFF,
                json("reason", reason, "summary", summary));
    }

    /** A JSON object from name/value pairs, in order (workflow code: the same bytes on every replay). */
    static String json(Object... namesAndValues) {
        Map<String, Object> fields = new LinkedHashMap<>();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            fields.put((String) namesAndValues[i], namesAndValues[i + 1]);
        }
        return JSON.writeValueAsString(fields);
    }
}
