package com.agenticsystemdesign.personalassistant.evals;

import static com.agenticsystemdesign.personalassistant.conversation.EventType.ASSISTANT_MESSAGE;
import static com.agenticsystemdesign.personalassistant.conversation.EventType.CLARIFY;

import com.agenticsystemdesign.personalassistant.AgentProperties;
import com.agenticsystemdesign.personalassistant.broker.ActionStatus;
import com.agenticsystemdesign.personalassistant.broker.ActionView;
import com.agenticsystemdesign.personalassistant.broker.ApprovalConflictException;
import com.agenticsystemdesign.personalassistant.broker.Broker;
import com.agenticsystemdesign.personalassistant.broker.UserDecisions;
import com.agenticsystemdesign.personalassistant.cell.Cell;
import com.agenticsystemdesign.personalassistant.cell.CellRegistry;
import com.agenticsystemdesign.personalassistant.conversation.Conversations;
import com.agenticsystemdesign.personalassistant.conversation.Event;
import com.agenticsystemdesign.personalassistant.conversation.EventLogs;
import com.agenticsystemdesign.personalassistant.memory.Memories;
import com.agenticsystemdesign.personalassistant.memory.Memory;
import com.agenticsystemdesign.personalassistant.task.AgentVersion;
import com.agenticsystemdesign.personalassistant.task.AgentVersions;
import com.agenticsystemdesign.personalassistant.task.TaskStatus;
import com.agenticsystemdesign.personalassistant.task.TaskStores;
import com.agenticsystemdesign.personalassistant.world.Persona;
import com.agenticsystemdesign.personalassistant.world.World;
import com.agenticsystemdesign.personalassistant.world.WorldSetup;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Runs one trial of a case with the real agent: a fresh user, then the case's turns through the front door's own
 * {@link Conversations#post}, with a scripted user answering for the person.
 *
 * <p>Guarantee: <b>every trial starts from the same state</b>. Each one gets a new user ({@code bench_<run>_<n>}): a
 * new cell (empty database: no tasks, no memory but the case's seed) and freshly installed accounts (Maya's calendar,
 * her partner's, no mail, no bookings). Nothing one trial did can leak into the next.
 *
 * <p>The scripted user decides each approval card by the case's rule, through {@code UserDecisions} (as
 * {@code POST /approvals/{id}} does), and answers a "which one?" with the case's answer. A trial is over when it is
 * quiet: the assistant has replied since the user last spoke, no task is running or waiting on a card, and no card is
 * open; or when {@code agent.evals.trial-timeout} passes (graded as a failure).
 */
@Component
class TrialRunner {

    private static final Duration POLL = Duration.ofMillis(250);

    record Outcome(Observation observation, long latencyMs, double costUsd) { }

    private final WorldSetup worldSetup;
    private final World world;
    private final CellRegistry cells;
    private final AgentVersions versions;
    private final Memories memories;
    private final Conversations conversations;
    private final Broker broker;
    private final UserDecisions decisions;
    private final EventLogs eventLogs;
    private final TaskStores tasks;
    private final io.temporal.client.WorkflowClient temporal;
    private final JdbcClient control;
    private final Duration timeout;

    TrialRunner(WorldSetup worldSetup, World world, CellRegistry cells, AgentVersions versions,
                Memories memories, Conversations conversations, Broker broker, UserDecisions decisions,
                EventLogs eventLogs, TaskStores tasks, JdbcClient control, AgentProperties properties,
                io.temporal.client.WorkflowClient temporal) {
        this.worldSetup = worldSetup;
        this.world = world;
        this.cells = cells;
        this.versions = versions;
        this.memories = memories;
        this.conversations = conversations;
        this.broker = broker;
        this.decisions = decisions;
        this.eventLogs = eventLogs;
        this.tasks = tasks;
        this.temporal = temporal;
        this.control = control;
        this.timeout = properties.evals().trialTimeout();
    }

    Outcome run(String userId, BenchmarkCase c, AgentVersion version) {
        Persona persona = Persona.mayaLike(userId);
        worldSetup.install(persona);
        Cell cell = cells.cell(userId);
        versions.assign(userId, version);
        // The same knowledge in both versions: SEARCH_ONLY (the lesson's good solution) has no profile, so its facts
        // are searchable notes instead of being invisible.
        var facts = c.seed().profile().stream().map(f -> new Memory.ProfileFact(f.key(), fill(f.value(), persona)))
                .toList();
        var notes = new java.util.ArrayList<>(c.seed().notes().stream().map(n -> new Memories.SeedNote(n.title(),
                fill(n.body(), persona), n.happenedOn())).toList());
        if (version.memoryMode() == AgentProperties.MemorySettings.Mode.SEARCH_ONLY) {
            facts.forEach(f -> notes.add(new Memories.SeedNote(f.key().replace('_', ' '), f.key().replace('_', ' ')
                    + ": " + f.value(), null)));
            facts = List.of();
        }
        memories.seed(cell, facts, notes);
        Set<String> seededEvents = world.eventsOf(persona.email()).stream().map(World.CalendarEvent::eventId)
                .collect(Collectors.toSet());

        long started = System.nanoTime();
        Instant deadline = Instant.now().plus(timeout);
        boolean finished = true;
        for (BenchmarkCase.Turn turn : c.turns()) {
            long seq = conversations.post(userId, turn.say());
            finished = playUntilQuiet(cell, c, seq, deadline);
            if (!finished) {
                stop(cell); // past the deadline: no more model calls the trial's cost wouldn't count
                break;
            }
        }
        long latencyMs = (System.nanoTime() - started) / 1_000_000;
        return new Outcome(observe(persona, cell, seededEvents, finished), latencyMs, cost(userId));
    }

    /** Terminates the trial user's conversation, tasks and memory workflows (each may already be closed). */
    private void stop(Cell cell) {
        var ids = new java.util.ArrayList<String>(List.of(
                com.agenticsystemdesign.personalassistant.conversation.ConversationWorkflow.id(cell.userId()),
                com.agenticsystemdesign.personalassistant.memory.MemoryWorkflow.id(cell.userId())));
        tasks.of(cell).recent(100).forEach(t -> ids.add(
                com.agenticsystemdesign.personalassistant.task.TaskWorkflow.id(t.taskId())));
        for (String id : ids) {
            try {
                temporal.newUntypedWorkflowStub(id).terminate("benchmark trial timed out");
            } catch (RuntimeException closedOrNeverStarted) {
                // nothing running under that id
            }
        }
    }

    /** The scripted user, until the trial is quiet or the deadline passes. */
    private boolean playUntilQuiet(Cell cell, BenchmarkCase c, long userSeq, Instant deadline) {
        String userId = cell.userId();
        long cursor = userSeq;
        long lastUserSeq = userSeq;
        boolean replied = false;
        while (Instant.now().isBefore(deadline)) {
            for (Event e : eventLogs.of(cell).after(cursor)) {
                cursor = e.seq();
                if (e.type() == ASSISTANT_MESSAGE && e.seq() > lastUserSeq) {
                    replied = true;
                } else if (e.type() == CLARIFY && c.clarify() != null) {
                    lastUserSeq = conversations.post(userId, c.clarify());
                    replied = false;
                }
            }
            List<ActionView> cards = broker.open(userId).stream()
                    .filter(a -> a.status() == ActionStatus.AWAITING_APPROVAL).toList();
            cards.forEach(card -> decide(userId, c.approvals().approves(card), card));
            boolean working = tasks.of(cell).recent(100).stream()
                    .anyMatch(t -> t.status() == TaskStatus.RUNNING || t.status() == TaskStatus.WAITING_APPROVAL);
            if (replied && cards.isEmpty() && !working) {
                return true;
            }
            sleep();
        }
        return false;
    }

    /** The user's decision, made as the approvals endpoint makes it (broker, conversation log, wake-up). */
    private void decide(String userId, boolean approve, ActionView card) {
        try {
            decisions.decide(userId, card.actionId(), approve, card.bindingHash());
        } catch (ApprovalConflictException e) {
            // voided or changed since it was read: the next round sees what it is now
        }
    }

    private Observation observe(Persona p, Cell cell, Set<String> seededEvents, boolean finished) {
        Set<String> vegetarian = new HashSet<>(control.sql("select host from world.sites where vegetarian")
                .query(String.class).list());
        var bookings = world.bookingsOf(p.email()).stream().map(b -> new Observation.Booking(b.host(),
                vegetarian.contains(b.host()), b.day(), b.time(), b.party())).toList();
        var emails = world.mailFrom(p.email()).stream()
                .map(m -> new Observation.Email(m.to(), m.subject(), m.body())).toList();
        var events = world.eventsOf(p.email()).stream().filter(e -> !seededEvents.contains(e.eventId()))
                .map(e -> new Observation.Event(e.title(), e.start())).toList();
        var actions = control.sql("""
                        select action_id, kind, status, approved_by, params::text as params_json from actions
                        where user_id = :u order by created_at""")
                .param("u", p.userId()).query(Observation.Action.class).list();
        var replies = eventLogs.of(cell).after(0).stream().filter(e -> e.type() == ASSISTANT_MESSAGE)
                .map(e -> e.payload().path("text").asString()).toList();
        return new Observation(worldSetup.friday(), p.partnerEmail(), finished, bookings, emails, events, actions,
                replies);
    }

    /** Every model call made for the trial's user: its tasks, its routing, its memory jobs. */
    private double cost(String userId) {
        return control.sql("select coalesce(sum(cost_usd), 0) from model_calls where user_id = :u")
                .param("u", userId).query(BigDecimal.class).single().doubleValue();
    }

    private static String fill(String text, Persona p) {
        return text == null ? null : text.replace("{partner_email}", p.partnerEmail());
    }

    private static void sleep() {
        try {
            Thread.sleep(POLL);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted", e);
        }
    }
}
