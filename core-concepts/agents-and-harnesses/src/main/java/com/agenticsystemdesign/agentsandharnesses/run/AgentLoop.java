package com.agenticsystemdesign.agentsandharnesses.run;

import com.agenticsystemdesign.agentsandharnesses.contracts.Findings;
import com.agenticsystemdesign.agentsandharnesses.contracts.HarnessResult;
import com.agenticsystemdesign.agentsandharnesses.contracts.InvestigateSpec;
import com.agenticsystemdesign.agentsandharnesses.contracts.InvestigateWorkflow;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelActivities;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelTurn;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelTurnRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunIds;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolActivities;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolCall;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolName;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolOutcome;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolScope;
import com.agenticsystemdesign.agentsandharnesses.contracts.Limits;
import com.agenticsystemdesign.agentsandharnesses.contracts.WorkspaceRef;
import com.agenticsystemdesign.agentsandharnesses.policy.ToolPolicy;
import com.agenticsystemdesign.agentsandharnesses.tools.PathGuard;
import com.agenticsystemdesign.agentsandharnesses.run.RunLimits.Stop;
import io.temporal.failure.ActivityFailure;
import io.temporal.failure.ChildWorkflowFailure;
import io.temporal.workflow.Async;
import io.temporal.workflow.Promise;
import io.temporal.workflow.Workflow;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * The agent loop, in workflow code: ask the model for a turn, run the calls it asked for, repeat until it finishes
 * or a limit stops it. Used by the run and by its subagent. What it guarantees, whatever the model sends:
 * <ul>
 *   <li>the model is offered the run's scope only, and a call outside it is refused here, before anything is
 *       scheduled: a refused call leaves no activity in the history;</li>
 *   <li>every call the model makes gets one tool result, linked by its id: from its tool activity, or, for a call
 *       refused here, failed for good or answered by the subagent, a {@link HarnessResult} the next model turn
 *       records before it asks the model again;</li>
 *   <li>read-only calls of one turn run as parallel activities, at most {@code maxParallelTools} at once; an edit
 *       runs alone, and moves the workspace on by one recorded edit. An edit whose activity fails for good stops
 *       the run: whether it was recorded is unknown, and the harness never guesses the workspace;</li>
 *   <li>a tool call the model garbled so badly its provider couldn't parse it (Ollama fails the request) is a
 *       failed call like a refused one: the turn is charged and over, the model is told, and it counts toward the
 *       repair limit;</li>
 *   <li>the turn cap, the budget, repeats and failed calls in a row stop it, decided by {@link RunLimits};</li>
 *   <li>the budget is counted by reservation: every model attempt is charged what it reported, or, if it never
 *       came back, what it declared before it spent anything (or, failing that, all it was allowed). The workflow
 *       makes the attempts, each with what is left, so the cap holds whatever dies, and nothing is inferred.</li>
 * </ul>
 * Run-record seqs are laid out in one place, {@link ModelTurnRequest}: each model turn returns its reply's seq, and
 * each tool activity scheduled after it takes the next one. Calls with a {@code HarnessResult} take theirs in the
 * next model turn. {@code finish_task} ends the loop and takes none.
 */
final class AgentLoop {

    private static final JsonMapper JSON = JsonMapper.shared();
    /** How an {@code investigate} result begins: the subagent's answer follows. */
    private static final String FINDINGS = "Findings:";

    private final String runId;
    private final String issueId;
    private final ToolScope scope;
    private final Limits frozen;
    private final RunLimits limits;
    private final boolean subagent;
    private final ModelActivities model = Workflow.newActivityStub(ModelActivities.class, ActivityPolicies.model());
    private final ToolActivities tools = Workflow.newActivityStub(ToolActivities.class, ActivityPolicies.tools());

    private WorkspaceRef workspace;
    private int turns;
    private double spentUsd;
    private double reservedUsd;
    private int nextSeq = 1;
    private int failuresInARow;
    private int investigations;
    private boolean wrapUpSent;
    private String lastText = "";
    private String summary = "";
    private final Map<String, Integer> seen = new HashMap<>();
    private final List<String> notes = new ArrayList<>();
    private final List<String> nextNotes = new ArrayList<>();
    private final List<HarnessResult> nextResults = new ArrayList<>();

    AgentLoop(String runId, String issueId, ToolScope scope, Limits limits, WorkspaceRef workspace,
              boolean subagent) {
        this.runId = runId;
        this.issueId = issueId;
        this.scope = scope;
        this.frozen = limits;
        this.limits = new RunLimits(limits);
        this.workspace = workspace;
        this.subagent = subagent;
    }

    /** Runs turns until the model finishes or a limit stops the loop. The hard deadline arrives as a cancellation. */
    Stop run(ActiveClock clock) {
        Stop stop = null;
        while (stop == null) {
            stop = limits.beforeTurn(turns, reservedUsd).orElse(null);
            if (stop == null) {
                if (clock.softPassed() && !wrapUpSent) {
                    wrapUpSent = true;
                    tell("Time is nearly up: wrap up now and call finish_task with what you found.");
                }
                stop = takeTurn(clock);
            }
        }
        if (stop != Stop.FINISHED) {
            notes.add("stopped: " + stop);
        }
        return stop;
    }

    /** The hard deadline cut the loop short (it arrives as a cancellation, so the loop can't note it itself). */
    void stoppedAtHardDeadline() {
        notes.add("stopped: " + Stop.HARD_DEADLINE);
    }

    private Stop takeTurn(ActiveClock clock) {
        ModelTurn turn = null;
        for (int attempt = 1; turn == null; attempt++) {
            double allowance = limits.allowance(reservedUsd);
            var request = new ModelTurnRequest(runId, turns + 1, nextSeq, attempt, allowance, nextResults, nextNotes,
                    scope, frozen, subagent);
            try {
                turn = model.nextTurn(request);
            } catch (ActivityFailure e) {
                String charged = charge(e, allowance);
                if (Failures.malformedToolCall(e)) {
                    return malformedToolCall(e, request, charged);
                }
                Stop stop = attemptFailed(e, attempt, charged);
                if (stop != null) {
                    return stop;
                }
                Workflow.sleep(ActivityPolicies.modelRetryDelay(attempt));
            }
        }
        turns++;
        spentUsd += turn.costUsd();
        reservedUsd += turn.costUsd();
        nextSeq = turn.seq() + 1;
        nextResults.clear();
        nextNotes.clear();
        if (!turn.text().isBlank()) {
            lastText = turn.text();
        }
        if (turn.toolCalls().isEmpty()) {
            if (subagent) {
                return Stop.FINISHED; // a subagent's answer is its text
            }
            tell("No tool call this turn: call a tool, or finish_task when you are done.");
            return null;
        }
        return runCalls(turn.toolCalls(), clock);
    }

    /**
     * Charges a model attempt that failed or never came back: what it reported; one that never came back, the
     * reservation it declared, or failing that all it was allowed, since nobody can say what it spent. Returns the
     * charge for the notes.
     */
    private String charge(ActivityFailure e, double allowance) {
        Optional<Double> reported = Failures.reported(e);
        double charge = reported.or(() -> Failures.declared(e)).orElse(allowance);
        reservedUsd += charge;
        spentUsd += reported.orElse(0.0);
        return String.format(Locale.ROOT, "charged $%.6f", charge);
    }

    /**
     * Decides after a charged model attempt failed: another attempt (null), or a stop. A cancelled attempt (hard
     * deadline, cancelled run) is rethrown: the run is ending.
     */
    private Stop attemptFailed(ActivityFailure e, int attempt, String charged) {
        if (Failures.cancelled(e)) {
            turns++;
            notes.add("model call cancelled in flight; " + charged + " (all it was allowed)");
            throw e;
        }
        Stop stop;
        if (Failures.budgetExhausted(e)) {
            stop = Stop.BUDGET;
        } else if (!Failures.retryable(e) || attempt >= ActivityPolicies.MODEL_ATTEMPTS) {
            stop = Stop.MODEL_FAILED;
        } else if (limits.allowance(reservedUsd) <= 0) {
            stop = Stop.BUDGET;
        } else {
            notes.add("model call attempt " + attempt + " failed (" + Failures.reason(e) + "); " + charged
                    + "; trying again");
            return null;
        }
        turns++;
        notes.add("model call failed for good (" + Failures.reason(e) + "); " + charged);
        return stop;
    }

    /**
     * The model's reply held a tool call its provider couldn't parse, so there is no call to answer: the turn (already
     * charged) is over, and counts as a failed call. Its attempt recorded the carried results and notes, not a reply,
     * so the next turn starts at the reply's seq and tells the model what went wrong.
     */
    private Stop malformedToolCall(ActivityFailure e, ModelTurnRequest request, String charged) {
        turns++;
        nextSeq = request.replySeq();
        nextResults.clear();
        nextNotes.clear();
        notes.add("model reply had a tool call that could not be parsed (" + Failures.reason(e) + "); " + charged);
        if (failed()) {
            return Stop.REPAIR_LIMIT;
        }
        tell("Your last reply had a tool call that could not be parsed, so nothing ran. Call the tool again, with "
                + "valid JSON arguments that match its schema.");
        return null;
    }

    private Stop runCalls(List<ToolCall> calls, ActiveClock clock) {
        int i = 0;
        while (i < calls.size()) {
            ToolCall call = calls.get(i);
            Optional<ToolName> tool = ToolName.fromWire(call.name()).filter(scope::allows);
            if (tool.isEmpty()) {
                answer(call, "Refused: " + PathGuard.shown(call.name()) + " is not a tool of this run.");
                if (failed()) {
                    return Stop.REPAIR_LIMIT;
                }
                i++;
                continue;
            }
            switch (tool.get()) {
                case FINISH_TASK -> {
                    summary = argument(call, "summary").orElse(call.argumentsJson());
                    notes.add("finish_task: " + summary);
                    if (i + 1 < calls.size()) {
                        notes.add("ignored " + (calls.size() - i - 1) + " calls after finish_task");
                    }
                    return Stop.FINISHED;
                }
                case INVESTIGATE -> {
                    if (!investigate(call, clock)) {
                        return Stop.REPAIR_LIMIT;
                    }
                    i++;
                }
                case EDIT_FILE -> {
                    Stop stop = edit(call);
                    if (stop != null) {
                        return stop;
                    }
                    i++;
                }
                default -> {
                    List<ToolCall> batch = batchFrom(calls, i);
                    int editCount = workspace.editCount();
                    for (ToolOutcome outcome : runBatch(batch)) {
                        Stop stop = apply(outcome, editCount);
                        if (stop != null) {
                            return stop;
                        }
                    }
                    i += batch.size();
                }
            }
        }
        return null;
    }

    /**
     * Runs one edit, alone. If its activity fails for good, nobody can say whether the edit was recorded before it
     * failed, so the workspace this run would carry on from is unknown: the run stops (INCOMPLETE, findings kept)
     * rather than guess. A retried attempt is safe (the edit log is keyed by the edit seq); only a lost one stops.
     */
    private Stop edit(ToolCall call) {
        int editCount = workspace.editCount();
        ToolOutcome outcome;
        try {
            outcome = tools.run(new ToolRequest(runId, nextSeq++, call, scope, workspace));
        } catch (ActivityFailure e) {
            if (Failures.cancelled(e)) {
                throw e;
            }
            notes.add(call.id() + " edit_file failed for good (" + Failures.reason(e)
                    + "); whether it was recorded is unknown, so the run stops");
            return Stop.EDIT_LOST;
        }
        return apply(outcome, editCount);
    }

    /** The read-only calls that follow each other from {@code start}, up to the parallel cap. */
    private List<ToolCall> batchFrom(List<ToolCall> calls, int start) {
        int end = start;
        while (end < calls.size() && end - start < frozen.maxParallelTools() && plainRead(calls.get(end))) {
            end++;
        }
        return calls.subList(start, end);
    }

    private boolean plainRead(ToolCall call) {
        return ToolName.fromWire(call.name()).filter(scope::allows)
                .filter(t -> t.readOnly() && t != ToolName.FINISH_TASK && t != ToolName.INVESTIGATE)
                .isPresent();
    }

    /**
     * Schedules every call of the batch before waiting on any: they run as parallel activities. A read that fails
     * for good is answered with an error result: the model can carry on without it.
     */
    private List<ToolOutcome> runBatch(List<ToolCall> batch) {
        List<Promise<ToolOutcome>> running = new ArrayList<>();
        for (ToolCall call : batch) {
            running.add(Async.function(tools::run, new ToolRequest(runId, nextSeq++, call, scope, workspace)));
        }
        List<ToolOutcome> outcomes = new ArrayList<>();
        for (int k = 0; k < batch.size(); k++) {
            try {
                outcomes.add(running.get(k).get());
            } catch (ActivityFailure e) {
                if (Failures.cancelled(e)) {
                    throw e;
                }
                ToolCall call = batch.get(k);
                String reason = "failed after retries (" + Failures.reason(e) + ")";
                nextResults.add(new HarnessResult(call.id(), call.name(), "Error: the call " + reason
                        + ". Try again later, or carry on without it."));
                outcomes.add(new ToolOutcome(call.id(), ToolOutcome.Status.ERROR, null, true, false,
                        call.name() + ": " + reason));
            }
        }
        return outcomes;
    }

    private Stop apply(ToolOutcome outcome, int editCountAtCall) {
        notes.add(outcome.noteLine());
        if (outcome.status() == ToolOutcome.Status.OK) {
            failuresInARow = 0;
        } else if (failed()) {
            return Stop.REPAIR_LIMIT;
        }
        if (outcome.editApplied()) {
            workspace = new WorkspaceRef(workspace.editsRunId(), workspace.baseRevision(), workspace.editCount() + 1);
        }
        if (outcome.resultHash() == null) {
            return null;
        }
        int times = seen.merge(RunLimits.repeatKey(outcome.resultHash(), editCountAtCall), 1, Integer::sum);
        return switch (limits.repeat(times)) {
            case NONE -> null;
            case NUDGE -> {
                tell(outcome.callId() + ": the same call gave the same result " + times
                        + " times. Try something different.");
                yield null;
            }
            case STOP -> {
                notes.add(outcome.callId() + ": the same call gave the same result " + times + " times");
                yield Stop.REPEATS;
            }
        };
    }

    /**
     * Starts the read-only subagent as a child workflow, with a slice of what is left and the active time left, and
     * answers the call with its findings. The slice is the child's budget, so its own loop holds it there; the
     * parent's budget is charged what the child's counted ({@link Findings#reservedUsd()}), or, if the child doesn't
     * come back (failed, cut off by the deadline), its whole slice, since nobody can say what it spent.
     *
     * @return false if the repair limit was reached
     */
    private boolean investigate(ToolCall call, ActiveClock clock) {
        Optional<String> question = argument(call, "question");
        if (question.isEmpty()) {
            answer(call, "Error: investigate needs {\"question\": \"...\"}.");
            return !failed();
        }
        if (frozen.subagent() == null) {
            answer(call, "Refused: this run may not start a subagent.");
            return !failed();
        }
        double slice = RunLimits.subagentSlice(limits.allowance(reservedUsd), frozen.subagent().budgetShare());
        var spec = new InvestigateSpec(runId, issueId, question.get(), workspace, ToolPolicy.forSubagent(scope),
                RunLimits.forSubagent(frozen, slice, clock.hardSecondsLeft()), frozen.subagent().findingsMaxChars());
        InvestigateWorkflow child = Workflow.newChildWorkflowStub(InvestigateWorkflow.class,
                ActivityPolicies.subagent(RunIds.subagent(runId, ++investigations)));
        double charge = slice;
        try {
            Findings findings = child.investigate(spec);
            charge = findings.reservedUsd();
            spentUsd += findings.spentUsd();
            failuresInARow = 0;
            String text = unlabelled(findings.lastText()) + (findings.notes().isEmpty() ? "" : "\nNotes: "
                    + String.join("; ", findings.notes()));
            nextResults.add(new HarnessResult(call.id(), call.name(), FINDINGS + " " + text));
            notes.add("investigate: " + question.get() + " -> " + findings.lastText());
            return true;
        } catch (ChildWorkflowFailure e) {
            if (Failures.cancelled(e)) {
                throw e;
            }
            answer(call, "Error: investigate failed (" + Failures.reason(e) + ").");
            return !failed();
        } finally {
            reservedUsd += charge;
        }
    }

    /** The subagent's answer without its own "Findings:" label, if it wrote one: the result carries one already. */
    private static String unlabelled(String answer) {
        String text = answer.strip();
        return text.regionMatches(true, 0, FINDINGS, 0, FINDINGS.length()) ? text.substring(FINDINGS.length()).strip()
                : text;
    }

    /** One more failed call in a row; true once the repair limit is reached. */
    private boolean failed() {
        return limits.repairExhausted(++failuresInARow);
    }

    /** A note the model reads next turn, also kept in the findings. */
    private void tell(String line) {
        nextNotes.add(line);
        notes.add(line);
    }

    /** The call's tool result, written by the harness (recorded by the next model turn), also kept in the findings. */
    private void answer(ToolCall call, String text) {
        nextResults.add(new HarnessResult(call.id(), call.name(), text));
        notes.add(call.id() + " " + text);
    }

    private static Optional<String> argument(ToolCall call, String field) {
        try {
            var value = JSON.readTree(call.argumentsJson()).path(field);
            return value.isString() && !value.stringValue().isBlank() ? Optional.of(value.stringValue())
                    : Optional.empty();
        } catch (JacksonException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    int turns() {
        return turns;
    }

    /** Spend metered as far as the run knows: replies, failed tries, the subagents' own. */
    double spentUsd() {
        return spentUsd;
    }

    /** What the budget has counted: {@link #spentUsd()} plus all a call that never came back could have spent. */
    double reservedUsd() {
        return reservedUsd;
    }

    WorkspaceRef workspace() {
        return workspace;
    }

    List<String> notes() {
        return notes;
    }

    String lastText() {
        return lastText;
    }

    String summary() {
        return summary;
    }
}
