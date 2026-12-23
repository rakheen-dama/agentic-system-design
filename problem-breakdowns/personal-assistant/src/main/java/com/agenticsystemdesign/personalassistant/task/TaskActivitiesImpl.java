package com.agenticsystemdesign.personalassistant.task;

import com.agenticsystemdesign.personalassistant.AgentProperties;
import com.agenticsystemdesign.personalassistant.AgentProperties.MemorySettings.Mode;
import com.agenticsystemdesign.personalassistant.broker.ActionStatus;
import com.agenticsystemdesign.personalassistant.broker.ActionView;
import com.agenticsystemdesign.personalassistant.cell.Cell;
import com.agenticsystemdesign.personalassistant.conversation.EventDraft;
import com.agenticsystemdesign.personalassistant.conversation.EventLog;
import com.agenticsystemdesign.personalassistant.conversation.EventType;
import com.agenticsystemdesign.personalassistant.conversation.LiveStream;
import com.agenticsystemdesign.personalassistant.gateway.BudgetExceededException;
import com.agenticsystemdesign.personalassistant.gateway.BudgetLedger;
import com.agenticsystemdesign.personalassistant.gateway.ContextOverflowException;
import com.agenticsystemdesign.personalassistant.gateway.DeltaSink;
import com.agenticsystemdesign.personalassistant.gateway.Message;
import com.agenticsystemdesign.personalassistant.gateway.ModelException;
import com.agenticsystemdesign.personalassistant.gateway.ModelGateway;
import com.agenticsystemdesign.personalassistant.gateway.ModelRequest;
import com.agenticsystemdesign.personalassistant.gateway.ModelResponse;
import com.agenticsystemdesign.personalassistant.gateway.ModelUnavailableException;
import com.agenticsystemdesign.personalassistant.gateway.ScriptedModel;
import com.agenticsystemdesign.personalassistant.gateway.ToolCall;
import com.agenticsystemdesign.personalassistant.memory.Memory;
import com.agenticsystemdesign.personalassistant.memory.MemoryCommands;
import com.agenticsystemdesign.personalassistant.trace.TraceLog;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Plumbing: {@link TaskActivities} for one cell. The loop's rules are in the workflow and the pure classes. */
class TaskActivitiesImpl implements TaskActivities {

    /** The prefix of every note the harness stores in the user's role; page text can't start a message with it. */
    static final String HARNESS_NOTE = "[Harness note] ";

    /** What the loop needs from the app, shared by every cell. */
    record Shared(AgentProperties props, ModelGateway gateway, BudgetLedger budgets, LiveStream live,
                  AgentVersions versions, TraceLog trace, MemoryCommands memoryJobs, JsonMapper json,
                  Supplier<java.time.LocalDate> today) { }

    private final Cell cell;
    private final Shared app;
    private final TaskStore store;
    private final EventLog log;
    private final Memory memory;
    private final ToolRunner tools;

    TaskActivitiesImpl(Cell cell, Shared app, TaskStore store, EventLog log, Memory memory,
                       ToolRunner tools) {
        this.cell = cell;
        this.app = app;
        this.store = store;
        this.log = log;
        this.memory = memory;
        this.tools = tools;
    }

    @Override
    public Begin begin(String taskId) {
        var t = app.props().task();
        return new Begin(new Limits(t.maxSteps(), t.runTimeout().toMillis(), t.repairLimit(),
                t.approvalWait().toMillis()), store.takenSeqs(taskId));
    }

    @Override
    public int startRun(String taskId, String runKey) {
        return store.startRun(taskId, runKey);
    }

    @Override
    public void takeMessages(String taskId, int run, List<TaskMessage> messages, List<CallRef> waiting) {
        var after = cell.broker().voidPending(taskId, "the user sent a new message");
        for (CallRef call : waiting) {
            ActionStatus s = after.stream().filter(a -> a.callId().equals(call.call().callId())
                    && a.taskId().equals(taskId)).map(ActionView::status).findFirst().orElse(ActionStatus.VOIDED);
            toolResult(call, s == ActionStatus.VOIDED ? "Voided: the user changed the request."
                    : "Not voided: it was already " + s + ".");
        }
        for (TaskMessage m : messages) {
            store.append(taskId, run, Message.user(m.text()), "msg:" + m.seq());
        }
        store.update(taskId, TaskStatus.RUNNING, null);
    }

    @Override
    public Step step(StepRequest r) {
        return beating(() -> doStep(r));
    }

    private Step doStep(StepRequest r) {
        String key = "r%d/s%d".formatted(r.run(), r.step());
        Optional<Message> saved = store.saved(r.taskId(), key + "/reply");
        if (saved.isPresent()) {
            return reply(r.taskId(), key, saved.get());
        }
        Task task = store.find(r.taskId()).orElseThrow();
        AgentVersion version = app.versions().forUser(cell.userId());
        var context = ContextAssembler.assemble(new ContextAssembler.Inputs(app.today().get(),
                version.memoryMode() == Mode.PROFILE_AND_SEARCH ? memory.profile() : List.of(),
                version.preloadNotes() > 0 ? memory.search(task.goal(), null, null, version.preloadNotes()) : List.of(),
                store.history(r.taskId()), r.notes(), app.props().context().historyTokens()));
        String budget = "task-" + r.taskId();
        app.budgets().open(budget, app.props().task().budgetUsd());
        var request = new ModelRequest(budget, cell.userId(), r.taskId(), key, ScriptedModel.AGENT, context,
                Tools.all(), app.props().model().replyTokens(), app.props().thinking().agent(), null, null);
        ModelResponse response;
        try {
            response = app.gateway().complete(request, sink(r.taskId()));
        } catch (BudgetExceededException e) {
            return stopped("BUDGET", e);
        } catch (ContextOverflowException e) {
            return stopped("CONTEXT", e);
        } catch (ModelUnavailableException e) {
            return stopped("MODEL_DOWN", e);
        } catch (ModelException e) {
            return stopped(ModelException.isMalformedToolCall(e) ? "MALFORMED" : "MODEL_DOWN", e);
        }
        if (response.toolCalls().isEmpty() && response.content().isBlank()) {
            return new Step("", List.of(), "EMPTY", String.valueOf(response.finishReason()));
        }
        List<ToolCall> calls = new ArrayList<>();
        for (int i = 0; i < response.toolCalls().size(); i++) {
            ToolCall c = response.toolCalls().get(i);
            String id = c.id() == null || c.id().isBlank() ? "%s-c%d".formatted(key, i + 1) : c.id();
            calls.add(new ToolCall(id, c.name(), c.arguments(), TaskStore.raw(c)));
        }
        if (!calls.isEmpty()) {
            app.live().deltaReset(cell.userId(), r.taskId()); // text beside tool calls isn't the answer
        }
        Message message = Message.assistant(response.content(), calls).withReplay(response.replay());
        store.append(r.taskId(), r.run(), message, key + "/reply"); // saved before any tool runs
        return reply(r.taskId(), key, message);
    }

    @Override
    public Outcome runTool(CallRef c) {
        return beating(() -> doRunTool(c));
    }

    private Outcome doRunTool(CallRef c) {
        if (store.saved(c.taskId(), resultKey(c)).isPresent()) {
            return new Outcome(true, null); // ran before this retry
        }
        event(EventType.PROGRESS, c.taskId(), "progress:" + c.taskId() + ":" + resultKey(c), "text",
                Tools.progress(c.call().name()));
        long start = System.nanoTime();
        var args = ToolGate.check(c.call().name(), c.call().arguments()).args();
        ToolResult result = tools.run(c.taskId(), c.call().callId(), c.call().name(), args);
        app.trace().toolCall(new TraceLog.ToolCallRecord(cell.userId(), c.taskId(), c.step(), c.call().callId(),
                c.call().name(), result.action() != null ? "awaiting_approval" : result.ok() ? "ok" : "error",
                (System.nanoTime() - start) / 1_000_000, null));
        if (result.action() == null) {
            toolResult(c, result.text());
        }
        return new Outcome(result.ok(), result.action());
    }

    @Override
    public void toolResult(CallRef c, String text) {
        store.append(c.taskId(), c.run(), Message.toolResult(c.call().callId(), c.call().name(), text), resultKey(c));
    }

    @Override
    public void askUser(CallRef c, String question) {
        toolResult(c, "Asked the user. Their answer comes as their next message.");
        event(EventType.ASSISTANT_MESSAGE, c.taskId(), "ask:" + c.taskId() + ":" + resultKey(c), "text", question,
                "asks", "true"); // a real question: the router checks the next message against it first
        status(c.taskId(), TaskStatus.WAITING_USER, question, resultKey(c));
    }

    @Override
    public ActionView action(String actionId) {
        return cell.broker().status(actionId);
    }

    @Override
    public List<ActionView> runnableActions(String taskId) {
        return cell.broker().runnable(taskId);
    }

    @Override
    public void lateResult(String taskId, int run, ActionView a) {
        String key = a.actionId() + ":" + a.status();
        if (a.status() == ActionStatus.UNKNOWN) {
            event(EventType.ASSISTANT_MESSAGE, taskId, "unconfirmed:" + key, "text", "I couldn't confirm whether "
                    + "this went through: " + a.summary() + ". Please check, and tell me on its card whether it happened.");
        } else {
            event(EventType.ACTION_RESULT, taskId, "action:" + key, "actionId", a.actionId(), "status",
                    a.status().name(), "summary", a.summary());
        }
        // The broker's status and summary only, never the provider's result text (a site's page): this row is stored
        // in the user's role, and the memory job skips harness notes when it looks for what the user said.
        store.append(taskId, run, Message.user(HARNESS_NOTE + "An earlier action is now " + a.status() + ": "
                + a.summary()), "late:" + key);
    }

    @Override
    public void actionUpdate(CallRef c, ActionView a, boolean executed) {
        String key = a.actionId() + ":" + a.status();
        if (executed) {
            event(EventType.ACTION_RESULT, c.taskId(), "action:" + key, "actionId", a.actionId(),
                    "status", a.status().name(), "summary", a.summary());
        }
        if (a.status() == ActionStatus.AWAITING_APPROVAL) {
            event(EventType.APPROVAL_REQUESTED, c.taskId(), "approval:" + a.actionId(), "actionId", a.actionId(),
                    "summary", a.summary());
            status(c.taskId(), TaskStatus.WAITING_APPROVAL, "Waiting for your approval: " + a.summary(), key);
        } else if (a.status().settled()) {
            toolResult(c, switch (a.status()) {
                case DONE -> "Done: " + a.summary() + (a.resultJson() == null ? "" : " " + a.resultJson());
                case REJECTED -> "The user rejected it.";
                case VOIDED -> "Voided: the user changed the request.";
                default -> "Failed: " + a.resultJson();
            });
            store.update(c.taskId(), TaskStatus.RUNNING, null);
        } else {
            String text = "I couldn't confirm whether this went through: " + a.summary() + ". Please check, and "
                    + "tell me on its card whether it happened.";
            event(EventType.ASSISTANT_MESSAGE, c.taskId(), "unconfirmed:" + key, "text", text);
            status(c.taskId(), TaskStatus.WAITING_USER, text, key);
        }
    }

    @Override
    public void finish(String taskId, int run, int step, String status, String message) {
        String key = "r%d/s%d".formatted(run, step);
        if (message != null) {
            event(EventType.ASSISTANT_MESSAGE, taskId, "harness:" + taskId + ":" + key, "text", message);
        }
        String summary = message != null ? message : store.history(taskId).getLast().message().content();
        status(taskId, TaskStatus.valueOf(status), summary, key);
        // Every run that ends teaches memory once (per task run): a run that ends with a question back still had
        // things worth keeping ("I'm visiting Seattle next week").
        if (TaskStatus.DONE.name().equals(status) || TaskStatus.WAITING_USER.name().equals(status)) {
            app.memoryJobs().taskFinished(cell.userId(), taskId, run);
        }
    }

    // ── Helpers ─────────────────────────────────────────────────────────────────────────────────────────────────

    /** A saved reply: its text goes to the user as the task's answer (once: the event's key is the step's). */
    private Step reply(String taskId, String key, Message m) {
        if (!m.hasToolCalls()) {
            // Not marked "asks": a plain reply's question is often a pleasantry ("anything else?"), which the answer
            // check took as answered by every request (seen live). Only ask_user's questions get that check.
            event(EventType.ASSISTANT_MESSAGE, taskId, "assistant:" + taskId + ":" + key, "text", m.content());
        }
        return new Step(m.content(),
                m.toolCalls().stream().map(c -> new Call(c.id(), c.name(), TaskStore.raw(c))).toList(), "OK", null);
    }

    private void status(String taskId, TaskStatus status, String summary, String key) {
        String line = summary.length() > 160 ? summary.substring(0, 157) + "..." : summary;
        store.update(taskId, status, line);
        event(EventType.TASK_STATUS, taskId, "status:" + taskId + ":" + key + ":" + status, "status", status.name(),
                "summary", line);
    }

    private void event(EventType type, String taskId, String dedupeKey, String... fields) {
        ObjectNode payload = app.json().createObjectNode();
        for (int i = 0; i < fields.length; i += 2) {
            payload.put(fields[i], fields[i + 1]);
        }
        log.append(new EventDraft(type, taskId, dedupeKey, payload));
    }

    private DeltaSink sink(String taskId) {
        return new DeltaSink() {
            @Override
            public void text(String delta) {
                app.live().delta(cell.userId(), taskId, delta);
            }

            @Override
            public void reset() {
                app.live().deltaReset(cell.userId(), taskId);
            }
        };
    }

    private static String resultKey(CallRef c) {
        return "r%d/s%d/%s/result".formatted(c.run(), c.step(), c.call().callId());
    }

    private static Step stopped(String stop, RuntimeException e) {
        return new Step("", List.of(), stop, e.getMessage());
    }

    /**
     * Heartbeats every 5 s while a model call or a tool runs: a live slow call keeps its activity alive, a dead worker
     * stops beating and Temporal retries the call on another within the heartbeat timeout (30 s), not after the
     * 10-minute start-to-close.
     */
    private static <T> T beating(java.util.function.Supplier<T> work) {
        var context = io.temporal.activity.Activity.getExecutionContext();
        Thread ticker = Thread.ofVirtual().start(() -> {
            try {
                while (!Thread.currentThread().isInterrupted()) {
                    context.heartbeat(null);
                    Thread.sleep(5_000);
                }
            } catch (InterruptedException | RuntimeException stop) {
                // the work ended (or the activity was cancelled): stop beating
            }
        });
        try {
            return work.get();
        } finally {
            ticker.interrupt();
        }
    }
}
