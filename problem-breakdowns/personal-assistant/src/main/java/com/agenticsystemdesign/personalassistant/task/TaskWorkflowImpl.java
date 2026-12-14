package com.agenticsystemdesign.personalassistant.task;

import com.agenticsystemdesign.personalassistant.broker.ActionStatus;
import com.agenticsystemdesign.personalassistant.broker.ActionView;
import com.agenticsystemdesign.personalassistant.broker.BrokerActivities;
import com.agenticsystemdesign.personalassistant.task.LoopGuard.Stop;
import com.agenticsystemdesign.personalassistant.task.TaskActivities.Call;
import com.agenticsystemdesign.personalassistant.task.TaskActivities.CallRef;
import com.agenticsystemdesign.personalassistant.task.TaskActivities.Outcome;
import com.agenticsystemdesign.personalassistant.task.TaskActivities.Step;
import com.agenticsystemdesign.personalassistant.task.TaskActivities.StepRequest;
import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.failure.ActivityFailure;
import io.temporal.workflow.Workflow;
import java.time.Duration;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Supplier;

/**
 * Component 4, the agent loop: one run of a task, owned by Temporal. Each step: take the user's new messages, ask the
 * model once, run the tools it asked for. A plain reply ends the run (done), {@code ask_user} waits for the user
 * (needs input), a proposed write waits for the user's card; the {@link LoopGuard} ends a run that goes nowhere.
 *
 * <p>Guarantees, and what makes them hold:
 * <ul>
 *   <li><b>The model never acts on a stale request.</b> New messages are taken before every model call; a message
 *       that arrived during the call means its tools don't run ("Not run"); and an action still waiting for approval
 *       when the user writes again is voided at the broker before the model is asked again, so the old card can't be
 *       approved any more.</li>
 *   <li><b>A write happens only once the broker says APPROVED.</b> The task never decides that: it re-reads the
 *       action's status after a signal, a new message or a durable timer, and only then asks the executor (on the
 *       trusted {@code broker} queue) to run it.</li>
 *   <li><b>Every saved tool call gets a result</b> (run, refused, voided, not run) before the next model call.</li>
 *   <li><b>Resumable.</b> Reply and tool calls are saved before any tool runs, each result after; a retried step
 *       returns what it saved.</li>
 * </ul>
 * Deterministic: activities, workflow time and pure classes only.
 */
public class TaskWorkflowImpl implements TaskWorkflow {

    static final String NEW_MESSAGE = "Not run: the user sent a new message.";

    private final TaskActivities records = Workflow.newActivityStub(TaskActivities.class,
            options(Duration.ofSeconds(30), 5, Duration.ofSeconds(20)));
    /** A model call or a tool: the gateway retries the provider itself; a second attempt is for a lost worker. */
    private final TaskActivities agent = Workflow.newActivityStub(TaskActivities.class,
            ActivityOptions.newBuilder(options(Duration.ofMinutes(10), 2, Duration.ofSeconds(10)))
                    .setHeartbeatTimeout(Duration.ofSeconds(30)).build()); // a dead worker is noticed in 30 s
    private final BrokerActivities executor = Workflow.newActivityStub(BrokerActivities.class,
            ActivityOptions.newBuilder(options(Duration.ofMinutes(1), 6, Duration.ofSeconds(10)))
                    .setTaskQueue(BrokerActivities.TASK_QUEUE).build());

    private final Map<Long, TaskMessage> inbox = new TreeMap<>();
    private final Set<Long> taken = new HashSet<>();
    private final Set<String> decided = new HashSet<>();
    /** Calls whose action waits on the user, by action id: their results come when it settles or is voided. */
    private final Map<String, CallRef> waiting = new LinkedHashMap<>();
    /** Actions the follow-up saw settle whose outcome isn't recorded yet. */
    private final Map<String, ActionView> unreported = new LinkedHashMap<>();
    private String taskId;
    private int run;
    private int step;
    private String status = "STARTING";
    private String waitingOn;
    /** The calls of the current step: on a failure, each gets a result. */
    private List<Call> stepCalls = List.of();
    private TaskActivities.Limits limits;
    private LoopGuard guard;

    @Override
    public void userMessage(TaskMessage message) {
        inbox.put(message.seq(), message);
    }

    @Override
    public void actionDecided(String actionId) {
        decided.add(actionId);
    }

    @Override
    public Control control() {
        return new Control(status, step, waitingOn);
    }

    @Override
    public void run(String taskId) {
        this.taskId = taskId;
        TaskActivities.Begin begin = records.begin(taskId);
        limits = begin.limits();
        taken.addAll(begin.takenSeqs());
        // One task run per pass. A message that arrives just as a run ends starts the next run here; none at all
        // means a delivery the task already took (a retried signal-with-start).
        // A decision with no message (the user said "it didn't happen, try again") starts a pass too: its action is
        // driven by followUp().
        int failedPasses = 0;
        for (int pass = 0; hasNewMessage() || !decided.isEmpty(); pass++) {
            decided.clear();
            if (!hasNewMessage() && unreported.isEmpty() && records.runnableActions(taskId).isEmpty()) {
                continue; // a decision that left nothing to drive (e.g. "it happened"): no run, the task stays as it is
            }
            run = records.startRun(taskId, Workflow.getInfo().getRunId() + "/" + pass);
            step = 0;
            guard = new LoopGuard(limits.maxSteps(), limits.runTimeoutMillis(), limits.repairLimit());
            try {
                if (!followUp() && !hasNewMessage()) {
                    continue; // nothing settled, nothing said: no model call
                }
                loop();
            } catch (ActivityFailure failure) {
                stopAfterFailure();
                if (++failedPasses >= 2) {
                    return; // activities keep failing: stop; the next message or decision starts a fresh run
                }
                // else: a message that arrived during the cleanup gets its own pass
            }
        }
    }

    /**
     * An activity gave up. Best effort, so the next run starts clean: void what waits on the user, give every call of
     * the step a result (a call that has one keeps it), and tell the user rather than leave the task RUNNING.
     */
    private void stopAfterFailure() {
        try {
            records.takeMessages(taskId, run, List.of(), List.copyOf(waiting.values())); // voids every pending card
            waiting.clear();
            notRun(stepCalls, "Not run: the run stopped.");
            end(Stop.FAILED);
        } catch (ActivityFailure again) {
            // Nothing more the workflow can do: the task row says RUNNING until the user writes again.
        }
    }

    private void loop() {
        List<String> notes = List.of();
        while (true) {
            takeMessages();
            stepCalls = List.of(); // the last step's calls all have results: a failure from here names only new ones
            var stop = guard.stop();
            if (stop.isPresent()) {
                end(stop.get());
                return;
            }
            status = "RUNNING";
            guard.stepped();
            step++;
            var request = new StepRequest(taskId, run, step, notes);
            Step out = timed(() -> agent.step(request));
            notes = List.of();
            stepCalls = out.calls();
            switch (out.stop()) {
                case "BUDGET", "CONTEXT", "MODEL_DOWN" -> {
                    end(Stop.valueOf(out.stop()));
                    return;
                }
                case "MALFORMED", "EMPTY" -> {
                    guard.failed();
                    notes = List.of("MALFORMED".equals(out.stop())
                            ? "Your last tool call could not be read (" + out.error() + "). Call the tool again "
                            + "with arguments that are a JSON object."
                            : "Your last reply was empty. Answer the user, or call a tool.");
                    continue;
                }
                default -> { }
            }
            if (out.calls().isEmpty()) {
                if (hasNewMessage()) {
                    continue; // the user already wrote more: the reply stands, the run goes on
                }
                status = TaskStatus.afterReply(out.text()).name(); // done, or a question back (needs_input)
                records.finish(taskId, run, step, status, null);
                return;
            }
            if (hasNewMessage()) {
                notRun(out.calls(), NEW_MESSAGE);
                continue;
            }
            runCalls(out.calls());
        }
    }

    private void runCalls(List<Call> calls) {
        for (int i = 0; i < calls.size(); i++) {
            var ref = new CallRef(taskId, run, step, calls.get(i));
            List<Call> rest = calls.subList(i + 1, calls.size());
            if (hasNewMessage()) {
                notRun(calls.subList(i, calls.size()), NEW_MESSAGE);
                return;
            }
            ToolGate.Verdict verdict = ToolGate.check(ref.call().name(), ref.call().arguments());
            if (!verdict.allowed()) {
                records.toolResult(ref, verdict.reason());
                guard.failed();
            } else if (Tools.ASK_USER.equals(ref.call().name())) {
                records.askUser(ref, verdict.args().path("question").asString());
                notRun(rest, "Not run: waiting for the user's answer.");
                status = TaskStatus.WAITING_USER.name();
                Workflow.await(this::hasNewMessage);
                return;
            } else {
                Outcome outcome = timed(() -> agent.runTool(ref));
                if (outcome.action() != null) {
                    waiting.put(outcome.action().actionId(), ref);
                    settle(ref, outcome.action());
                } else if (outcome.ok()) {
                    guard.succeeded();
                } else {
                    guard.failed();
                }
            }
            if (guard.stop().isPresent()) {
                notRun(rest, "Not run: the run was stopped.");
                return;
            }
        }
    }

    /**
     * Follows a proposed action until it settles, or until the user writes again (it stays in {@code waiting}: the
     * next {@link #takeMessages} voids it). Approval comes only from the broker's status, re-read after every wake-up.
     */
    private void settle(CallRef ref, ActionView proposed) {
        String id = proposed.actionId();
        ActionView view = proposed;
        ActionStatus told = null;
        boolean executorGaveUp = false;
        while (!view.status().settled()) {
            boolean runnable = view.status() == ActionStatus.APPROVED || view.status() == ActionStatus.EXECUTING;
            if (runnable && !executorGaveUp) {
                try {
                    view = executor.execute(id);
                    records.actionUpdate(ref, view, true);
                    told = view.status();
                } catch (ActivityFailure failure) {
                    view = records.action(id);
                    executorGaveUp = true; // wait before trying again, as with an unknown result
                }
                continue;
            }
            if (hasNewMessage()) {
                return; // the user wrote while it was proposed: it stays in waiting, and takeMessages voids it unseen
            }
            if (view.status() != told) {
                records.actionUpdate(ref, view, false); // a card to approve, or "I couldn't confirm it"
                told = view.status();
            }
            status = view.status() == ActionStatus.AWAITING_APPROVAL ? TaskStatus.WAITING_APPROVAL.name()
                    : TaskStatus.WAITING_USER.name();
            waitingOn = id;
            Workflow.await(Duration.ofMillis(limits.approvalWaitMillis()),
                    () -> decided.contains(id) || hasNewMessage());
            decided.remove(id);
            waitingOn = null;
            if (hasNewMessage()) {
                return;
            }
            executorGaveUp = false;
            view = records.action(id);
        }
        if (view.status() != told) {
            records.actionUpdate(ref, view, false);
        }
        waiting.remove(id);
        status = "RUNNING";
    }

    /** Saves the user's new messages (after voiding what waited on them), in seq order, once each. */
    private void takeMessages() {
        List<TaskMessage> fresh = inbox.values().stream().filter(m -> !taken.contains(m.seq())).toList();
        inbox.clear();
        if (fresh.isEmpty()) {
            return;
        }
        fresh.forEach(m -> taken.add(m.seq()));
        records.takeMessages(taskId, run, fresh, List.copyOf(waiting.values()));
        waiting.clear();
        guard.newTurn();
        followUp();
    }

    /**
     * Drives the task's actions that no call waits on but that aren't settled: approved again after an UNKNOWN, or
     * left EXECUTING when the executor gave up and the user wrote. Each goes to the executor (which recovers it);
     * what happened goes to the user and, as a harness note, to the model. An action is never left behind because the
     * conversation moved on. Returns whether anything settled.
     */
    private boolean followUp() {
        for (ActionView open : records.runnableActions(taskId)) {
            if (waiting.containsKey(open.actionId())) {
                continue; // settle() drives it
            }
            try {
                ActionView view = executor.execute(open.actionId());
                if (view.status().settled() || view.status() == ActionStatus.UNKNOWN) {
                    unreported.put(view.actionId(), view);
                }
            } catch (ActivityFailure failure) {
                // still EXECUTING: the next message or decision tries again
            }
        }
        // Report what settled, keeping any report that failed for the next follow-up: once settled, an action is no
        // longer "runnable", so its outcome would otherwise never reach the user or the model.
        boolean reported = false;
        for (var it = unreported.values().iterator(); it.hasNext(); ) {
            try {
                records.lateResult(taskId, run, it.next());
                it.remove();
                reported = true;
            } catch (ActivityFailure failure) {
                break;
            }
        }
        return reported;
    }

    private boolean hasNewMessage() {
        return inbox.keySet().stream().anyMatch(seq -> !taken.contains(seq));
    }

    private void notRun(List<Call> calls, String reason) {
        calls.forEach(c -> records.toolResult(new CallRef(taskId, run, step, c), reason));
    }

    private void end(Stop stop) {
        records.finish(taskId, run, step, TaskStatus.WAITING_USER.name(), LoopGuard.message(stop));
        status = TaskStatus.WAITING_USER.name();
    }

    /** Active time: what the model and the tools took, never the waits. */
    private <T> T timed(Supplier<T> work) {
        long start = Workflow.currentTimeMillis();
        try {
            return work.get();
        } finally {
            guard.worked(Workflow.currentTimeMillis() - start);
        }
    }

    private static ActivityOptions options(Duration timeout, int attempts, Duration maxInterval) {
        return ActivityOptions.newBuilder()
                .setStartToCloseTimeout(timeout)
                .setRetryOptions(RetryOptions.newBuilder().setInitialInterval(Duration.ofSeconds(1))
                        .setBackoffCoefficient(2).setMaximumInterval(maxInterval).setMaximumAttempts(attempts).build())
                .build();
    }
}
