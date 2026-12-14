package com.agenticsystemdesign.personalassistant.task;

import com.agenticsystemdesign.personalassistant.broker.ActionView;
import io.temporal.activity.ActivityInterface;
import java.util.List;

/**
 * Everything the task workflow does outside itself, built per cell (so it reaches only that user's database and
 * broker session). Every method is safe to retry: appends are idempotent by dedupe key, and a step or a tool whose
 * output is saved returns it instead of running again.
 */
@ActivityInterface(namePrefix = "Task")
public interface TaskActivities {

    /** {@code agent.task.*}, read by an activity so a config change reaches a task at its next run, never mid-run. */
    record Limits(int maxSteps, long runTimeoutMillis, int repairLimit, long approvalWaitMillis) { }

    /** @param takenSeqs the conversation seqs of the user messages the task already has (a redelivery is ignored) */
    record Begin(Limits limits, List<Long> takenSeqs) { }

    /** A tool call as the model wrote it. */
    record Call(String callId, String name, String arguments) { }

    /** A call of one step of one run: names its saved rows. */
    record CallRef(String taskId, int run, int step, Call call) { }

    /** @param notes harness notes for this call only */
    record StepRequest(String taskId, int run, int step, List<String> notes) { }

    /**
     * @param stop OK | MALFORMED (the provider couldn't parse the model's call) | EMPTY (no text, no call) | BUDGET |
     *             CONTEXT | MODEL_DOWN
     */
    record Step(String text, List<Call> calls, String stop, String error) { }

    /** @param action the action the call proposed (its result comes when it settles), or null: the result is saved */
    record Outcome(boolean ok, ActionView action) { }

    Begin begin(String taskId);

    /** RUNNING, runs + 1 (idempotent per run key); returns the run number. */
    int startRun(String taskId, String runKey);

    /**
     * The user wrote again: void every pending action of the task (a result per waiting call; a proposal whose tool
     * call failed is voided too, though no call waits on it), then save the messages.
     */
    void takeMessages(String taskId, int run, List<TaskMessage> messages, List<CallRef> waiting);

    /** One model call: assemble, stream, save the reply and its tool calls before any tool runs. */
    Step step(StepRequest request);

    /** Shows the progress line, runs the call, saves its result (or returns the action it proposed). */
    Outcome runTool(CallRef call);

    void toolResult(CallRef call, String text);

    /** {@code ask_user}: the question goes to the user, the task waits (WAITING_USER). */
    void askUser(CallRef call, String question);

    ActionView action(String actionId);

    /**
     * Tells the user where an action stands; a settled one's result is saved for the model.
     *
     * @param executed the executor just ran it (an ACTION_RESULT event)
     */
    void actionUpdate(CallRef call, ActionView view, boolean executed);

    /** The task's actions still APPROVED or EXECUTING: approved again after an UNKNOWN, or abandoned mid-send. */
    List<ActionView> runnableActions(String taskId);

    /**
     * An action no call waits on any more has settled: the user sees it (ACTION_RESULT, or "I couldn't confirm"), and
     * the model is told by a harness note in the history.
     */
    void lateResult(String taskId, int run, ActionView action);

    /** The run ends: DONE (then the memory job), or WAITING_USER with the harness's {@code message}. */
    void finish(String taskId, int run, int step, String status, String message);
}
