package com.agenticsystemdesign.agentsandharnesses.run;

import com.agenticsystemdesign.agentsandharnesses.contracts.Findings;
import com.agenticsystemdesign.agentsandharnesses.contracts.InvestigateSpec;
import com.agenticsystemdesign.agentsandharnesses.contracts.InvestigateWorkflow;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelActivities;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelTurn;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelTurnRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolActivities;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolCall;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolName;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolOutcome;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolScope;
import com.agenticsystemdesign.agentsandharnesses.contracts.WorkspaceRef;
import com.agenticsystemdesign.agentsandharnesses.policy.ToolPolicy;
import com.agenticsystemdesign.agentsandharnesses.run.RunLimits.Stop;
import io.temporal.failure.ActivityFailure;
import io.temporal.failure.ChildWorkflowFailure;
import io.temporal.workflow.Async;
import io.temporal.workflow.Promise;
import io.temporal.workflow.Workflow;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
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
 *   <li>read-only calls of one turn run as parallel activities, at most {@code maxParallelTools} at once; an edit
 *       runs alone, and moves the workspace on by one recorded edit;</li>
 *   <li>the turn cap, the budget, repeats and failed calls in a row stop it, decided by {@link RunLimits}.</li>
 * </ul>
 * Run-record seqs: the task is 0; each model turn takes one seq (two with harness notes), each scheduled tool call
 * the next one. Refused calls, {@code finish_task} and {@code investigate} take none: the model hears about them in
 * the next turn's harness notes.
 */
final class AgentLoop {

    private static final JsonMapper JSON = JsonMapper.shared();

    private final String runId;
    private final String issueId;
    private final ToolScope scope;
    private final RunLimits limits;
    private final RunSettings settings;
    private final boolean subagent;
    private final ModelActivities model = Workflow.newActivityStub(ModelActivities.class, ActivityPolicies.model());
    private final ToolActivities tools = Workflow.newActivityStub(ToolActivities.class, ActivityPolicies.tools());

    private WorkspaceRef workspace;
    private int turns;
    private double spentUsd;
    private int nextSeq = 1;
    private int failuresInARow;
    private int investigations;
    private boolean wrapUpSent;
    private String lastText = "";
    private String summary = "";
    private final Map<String, Integer> seen = new HashMap<>();
    private final List<String> notes = new ArrayList<>();
    private final List<String> nextNotes = new ArrayList<>();

    AgentLoop(String runId, String issueId, ToolScope scope, RunLimits limits, RunSettings settings,
              WorkspaceRef workspace, boolean subagent) {
        this.runId = runId;
        this.issueId = issueId;
        this.scope = scope;
        this.limits = limits;
        this.settings = settings;
        this.workspace = workspace;
        this.subagent = subagent;
    }

    /** Runs turns until the model finishes or a limit stops the loop. The hard deadline arrives as a cancellation. */
    Stop run(ActiveClock clock) {
        Stop stop = null;
        while (stop == null) {
            stop = limits.beforeTurn(turns, spentUsd).orElse(null);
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
        double allowance = limits.allowance(spentUsd);
        ModelTurn turn;
        try {
            turn = model.nextTurn(new ModelTurnRequest(runId, turns + 1, nextSeq, allowance, nextNotes, scope,
                    subagent));
        } catch (ActivityFailure e) {
            // The call was scheduled and never came back (failed for good, or cancelled mid-flight by the hard
            // deadline or a cancelled run): nobody can say what it spent, so charge all it could.
            turns++;
            spentUsd += allowance;
            if (Failures.cancelled(e)) {
                notes.add("model call cancelled in flight; charged its whole allowance");
                throw e;
            }
            notes.add("model call failed for good (" + Failures.reason(e) + "); charged its whole allowance");
            return Failures.budgetExhausted(e) ? Stop.BUDGET : Stop.MODEL_FAILED;
        }
        turns++;
        spentUsd += turn.costUsd();
        nextSeq = turn.seq() + 1;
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

    private Stop runCalls(List<ToolCall> calls, ActiveClock clock) {
        int i = 0;
        while (i < calls.size()) {
            ToolCall call = calls.get(i);
            Optional<ToolName> tool = ToolName.fromWire(call.name()).filter(scope::allows);
            if (tool.isEmpty()) {
                tell(call.id() + " " + call.name() + ": refused, not a tool of this run");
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

    /** An edit alone, or the read-only calls that follow each other from {@code start}, up to the parallel cap. */
    private List<ToolCall> batchFrom(List<ToolCall> calls, int start) {
        if (!plainRead(calls.get(start))) {
            return List.of(calls.get(start));
        }
        int end = start;
        while (end < calls.size() && end - start < settings.maxParallelTools() && plainRead(calls.get(end))) {
            end++;
        }
        return calls.subList(start, end);
    }

    private boolean plainRead(ToolCall call) {
        return ToolName.fromWire(call.name()).filter(scope::allows)
                .filter(t -> t.readOnly() && t != ToolName.FINISH_TASK && t != ToolName.INVESTIGATE)
                .isPresent();
    }

    /** Schedules every call of the batch before waiting on any: they run as parallel activities. */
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
                String line = call.id() + " " + call.name() + ": failed after retries (" + Failures.reason(e) + ")";
                nextNotes.add(line);
                outcomes.add(new ToolOutcome(call.id(), ToolOutcome.Status.ERROR, null, true, false, line));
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
     * Starts the read-only subagent as a child workflow, with a slice of what is left and the active time left. The
     * slice is charged up front: the parent never counts on hearing what the child really spent.
     *
     * @return false if the repair limit was reached
     */
    private boolean investigate(ToolCall call, ActiveClock clock) {
        Optional<String> question = argument(call, "question");
        if (question.isEmpty()) {
            tell(call.id() + " investigate: needs {\"question\": \"...\"}");
            return !failed();
        }
        double slice = RunLimits.subagentSlice(limits.allowance(spentUsd), settings.subagentBudgetShare());
        var spec = new InvestigateSpec(runId, issueId, question.get(), workspace, ToolPolicy.forSubagent(scope),
                settings.subagentMaxTurns(), slice, clock.hardSecondsLeft(), settings.subagentFindingsMaxChars());
        InvestigateWorkflow child = Workflow.newChildWorkflowStub(InvestigateWorkflow.class,
                ActivityPolicies.subagent(runId + "-investigate-" + (++investigations)));
        spentUsd += slice;
        try {
            Findings findings = child.investigate(spec);
            failuresInARow = 0;
            String text = findings.lastText() + (findings.notes().isEmpty() ? "" : " | " + String.join("; ",
                    findings.notes()));
            tell(call.id() + " investigate findings: " + text);
            notes.add("investigate: " + question.get() + " -> " + findings.lastText());
            return true;
        } catch (ChildWorkflowFailure e) {
            if (Failures.cancelled(e)) {
                throw e;
            }
            tell(call.id() + " investigate failed: " + Failures.reason(e));
            return !failed();
        }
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

    double spentUsd() {
        return spentUsd;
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
