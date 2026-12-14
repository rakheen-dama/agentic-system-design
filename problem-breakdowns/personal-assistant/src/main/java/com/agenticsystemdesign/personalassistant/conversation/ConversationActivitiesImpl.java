package com.agenticsystemdesign.personalassistant.conversation;

import com.agenticsystemdesign.personalassistant.AgentProperties;
import com.agenticsystemdesign.personalassistant.cell.Cell;
import com.agenticsystemdesign.personalassistant.conversation.RouteChoice.Decision;
import com.agenticsystemdesign.personalassistant.conversation.RouteChoice.Offer;
import com.agenticsystemdesign.personalassistant.gateway.BudgetLedger;
import com.agenticsystemdesign.personalassistant.gateway.ModelGateway;
import com.agenticsystemdesign.personalassistant.gateway.ModelRequest;
import com.agenticsystemdesign.personalassistant.gateway.ScriptedModel;
import com.agenticsystemdesign.personalassistant.task.Task;
import com.agenticsystemdesign.personalassistant.task.TaskMessage;
import com.agenticsystemdesign.personalassistant.task.TaskStore;
import com.agenticsystemdesign.personalassistant.task.TaskWorkflow;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

/** Plumbing: {@link ConversationActivities} for one cell. The routing rules are {@link RouteChoice}'s. */
class ConversationActivitiesImpl implements ConversationActivities {

    private static final Logger log = LoggerFactory.getLogger("harness");
    /** A finished task is still offered to the router this long after its last update. */
    private static final Duration RECENT = Duration.ofDays(1);
    private static final int MAX_OFFERED = 8;

    record Shared(AgentProperties props, ModelGateway gateway, BudgetLedger budgets, WorkflowClient client,
                  JsonMapper json, Supplier<LocalDate> today) { }

    private final Cell cell;
    private final Shared app;
    private final EventLog events;
    private final TaskStore tasks;

    ConversationActivitiesImpl(Cell cell, Shared app, EventLog events, TaskStore tasks) {
        this.cell = cell;
        this.app = app;
        this.events = events;
        this.tasks = tasks;
    }

    @Override
    public long saveMessage(String updateId, String text) {
        var payload = app.json().createObjectNode().put("text", text);
        return events.append(new EventDraft(EventType.USER_MESSAGE, null, "user:" + updateId, payload)).seq();
    }

    @Override
    public Route route(RouteRequest r) {
        List<Offer> offered = r.candidateTaskIds().isEmpty() ? offered()
                : r.candidateTaskIds().stream().flatMap(id -> tasks.find(id).stream()).map(this::offer).toList();
        // A new task's goal, if the router names none: the message, or the one an open question is about.
        String goalIfNew = r.earlier().isEmpty() ? r.message().text() : r.earlier().getFirst().text();
        Decision decision = RouteChoice.withoutModel(offered, goalIfNew)
                .or(() -> answersOpenQuestion(r, offered))
                .orElseGet(() -> ask(r, offered, goalIfNew));
        if (decision.kind() == RouteChoice.Kind.CLARIFY) {
            var payload = app.json().createObjectNode().put("question", decision.question());
            var candidates = payload.putArray("candidates");
            decision.candidates().forEach(o -> candidates.addObject().put("taskId", o.taskId()).put("goal", o.goal()));
            events.append(new EventDraft(EventType.CLARIFY, null, "clarify:" + r.message().seq(), payload));
        }
        return new Route(decision.kind().name(), decision.taskId(), decision.goal(),
                decision.candidates().stream().map(Offer::taskId).toList());
    }

    @Override
    public void couldNotRoute(TaskMessage message) {
        events.append(new EventDraft(EventType.ASSISTANT_MESSAGE, null, "unrouted:" + message.seq(),
                app.json().createObjectNode().put("text", "Sorry, I couldn't work out what that message is about. "
                        + "Could you send it again?")));
    }

    @Override
    public String createTask(long seq, String goal) {
        String taskId = cell.userId() + "-" + seq;
        tasks.create(taskId, goal);
        return taskId;
    }

    @Override
    public void deliver(String taskId, List<TaskMessage> messages) {
        for (TaskMessage m : messages) {
            TaskWorkflow task = app.client().newWorkflowStub(TaskWorkflow.class, WorkflowOptions.newBuilder()
                    .setWorkflowId(TaskWorkflow.id(taskId)).setTaskQueue(cell.taskQueue()).build());
            var start = app.client().newSignalWithStartRequest();
            start.add(task::run, taskId);
            start.add(task::userMessage, m);
            app.client().signalWithStart(start); // a finished task starts its next run
        }
    }

    /**
     * If the assistant's newest line is an offered task's question ({@code ask_user}) and the message answers it, that
     * task. One yes/no call; any doubt (no, garbled, failed) falls through to the full routing.
     */
    private Optional<Decision> answersOpenQuestion(RouteRequest r, List<Offer> offered) {
        if (!r.earlier().isEmpty()) {
            return Optional.empty(); // a clarification is being answered: that has its own candidates
        }
        var last = events.last(1, List.of(EventType.ASSISTANT_MESSAGE, EventType.CLARIFY));
        if (last.isEmpty() || !last.getFirst().payload().path("asks").asString("").equals("true")) {
            return Optional.empty();
        }
        String taskId = last.getFirst().taskId();
        Optional<Offer> asking = offered.stream().filter(o -> o.taskId().equals(taskId)).findFirst();
        if (asking.isEmpty()) {
            return Optional.empty();
        }
        try {
            var answer = app.gateway().complete(new ModelRequest(budget(), cell.userId(), null,
                    "answers/" + r.message().seq(), ScriptedModel.ANSWER_CHECK,
                    RouteChoice.answersPrompt(last.getFirst().payload().path("text").asString(""), r.message().text()),
                    List.of(), 64, false, RouteChoice.ANSWERS_SCHEMA, 0.0));
            return RouteChoice.answers(answer.content())
                    ? Optional.of(new Decision(RouteChoice.Kind.TASK, taskId, null, null, List.of()))
                    : Optional.empty();
        } catch (RuntimeException e) {
            log.warn("user {}: the answer check failed ({}), routing as usual", cell.userId(), e.getMessage());
            return Optional.empty();
        }
    }

    private String budget() {
        String budget = "user-" + cell.userId() + "-" + app.today().get();
        app.budgets().open(budget, app.props().user().dailyBudgetUsd());
        return budget;
    }

    /** The router's call: the recent conversation and the offered tasks; its answer checked by RouteChoice. */
    private Decision ask(RouteRequest r, List<Offer> offered, String goalIfNew) {
        List<String> recent = events.last(app.props().context().recentMessages(),
                        List.of(EventType.USER_MESSAGE, EventType.ASSISTANT_MESSAGE, EventType.CLARIFY)).stream()
                .map(e -> switch (e.type()) {
                    case USER_MESSAGE -> "user: " + e.payload().path("text").asString("");
                    case CLARIFY -> "assistant (asking): " + e.payload().path("question").asString("");
                    default -> "assistant" + (e.taskId() == null ? "" : " (task " + e.taskId() + ")") + ": "
                            + e.payload().path("text").asString("");
                }).toList();
        String message = r.earlier().isEmpty() ? r.message().text() : r.message().text()
                + " (the answer to my question about: \"" + r.earlier().getFirst().text() + "\")";
        try {
            var answer = app.gateway().complete(new ModelRequest(budget(), cell.userId(), null,
                    "route/" + r.message().seq(), ScriptedModel.ROUTER, RouteChoice.prompt(offered, recent, message,
                            r.earlier().isEmpty()), List.of(), 256, app.props().thinking().router(),
                    RouteChoice.schema(offered, r.earlier().isEmpty()), 0.0));
            return RouteChoice.decide(answer.content(), offered, goalIfNew);
        } catch (RuntimeException e) {
            log.warn("user {}: the router failed ({}), asking the user instead", cell.userId(), e.getMessage());
            return RouteChoice.decide(null, offered, goalIfNew); // no answer: ask, never guess
        }
    }

    private List<Offer> offered() {
        Instant recent = Instant.now().minus(RECENT);
        return tasks.recent(50).stream().filter(t -> t.status().open() || t.updatedAt().isAfter(recent))
                .limit(MAX_OFFERED).map(this::offer).toList();
    }

    private Offer offer(Task t) {
        return new Offer(t.taskId(), t.goal(), t.summary(), t.status().name());
    }
}
