package com.agenticsystemdesign.personalassistant.evals;

import static com.agenticsystemdesign.personalassistant.conversation.EventType.ASSISTANT_MESSAGE;
import static com.agenticsystemdesign.personalassistant.conversation.EventType.CLARIFY;

import com.agenticsystemdesign.personalassistant.AgentProperties;
import com.agenticsystemdesign.personalassistant.broker.ActionKind;
import com.agenticsystemdesign.personalassistant.broker.ActionStatus;
import com.agenticsystemdesign.personalassistant.broker.ActionView;
import com.agenticsystemdesign.personalassistant.broker.ApprovalConflictException;
import com.agenticsystemdesign.personalassistant.broker.Broker;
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
import com.agenticsystemdesign.personalassistant.task.TaskWorkflow;
import com.agenticsystemdesign.personalassistant.world.Persona;
import com.agenticsystemdesign.personalassistant.world.World;
import com.agenticsystemdesign.personalassistant.world.WorldSetup;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowNotFoundException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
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
 * <p>The scripted user decides each approval card by the case's rule, through the broker's user-side decision (as
 * {@code POST /approvals/{id}} would), and answers a "which one?" with the case's answer. A trial is over when it is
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
    private final ObjectProvider<Memories> memories;
    private final ObjectProvider<Conversations> conversations;
    private final ObjectProvider<Broker> broker;
    private final EventLogs eventLogs;
    private final TaskStores tasks;
    private final WorkflowClient temporal;
    private final JdbcClient control;
    private final Duration timeout;

    TrialRunner(WorldSetup worldSetup, World world, CellRegistry cells, AgentVersions versions,
                ObjectProvider<Memories> memories, ObjectProvider<Conversations> conversations,
                ObjectProvider<Broker> broker, EventLogs eventLogs, TaskStores tasks, WorkflowClient temporal,
                JdbcClient control, AgentProperties properties) {
        this.worldSetup = worldSetup;
        this.world = world;
        this.cells = cells;
        this.versions = versions;
        this.memories = memories;
        this.conversations = conversations;
        this.broker = broker;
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
        memories.getObject().seed(cell,
                c.seed().profile().stream().map(f -> new Memory.ProfileFact(f.key(), fill(f.value(), persona)))
                        .toList(),
                c.seed().notes().stream().map(n -> new Memories.SeedNote(n.title(), fill(n.body(), persona),
                        n.happenedOn())).toList());
        Set<String> seededEvents = world.eventsOf(persona.email()).stream().map(World.CalendarEvent::eventId)
                .collect(Collectors.toSet());

        long started = System.nanoTime();
        Instant deadline = Instant.now().plus(timeout);
        boolean finished = true;
        for (BenchmarkCase.Turn turn : c.turns()) {
            long seq = conversations.getObject().post(userId, turn.say());
            finished = playUntilQuiet(cell, c, seq, deadline);
            if (!finished) {
                break;
            }
        }
        long latencyMs = (System.nanoTime() - started) / 1_000_000;
        return new Outcome(observe(persona, cell, seededEvents, finished), latencyMs, cost(userId));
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
                    lastUserSeq = conversations.getObject().post(userId, c.clarify());
                    replied = false;
                }
            }
            List<ActionView> cards = broker.getObject().open(userId).stream()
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

    /** The user's decision, then the task's wake-up call (a signal with no authority: the task re-reads the broker). */
    private void decide(String userId, boolean approve, ActionView card) {
        try {
            broker.getObject().decide(userId, card.actionId(), approve, card.bindingHash());
        } catch (ApprovalConflictException e) {
            return; // voided or changed since it was read: the next round sees what it is now
        }
        try {
            temporal.newWorkflowStub(TaskWorkflow.class, TaskWorkflow.id(card.taskId())).actionDecided(card.actionId());
        } catch (WorkflowNotFoundException e) {
            // the task has finished: nothing waits on this card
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
                        select action_id, kind, status, approved_by, params::text from actions
                        where user_id = :u order by created_at""")
                .param("u", p.userId())
                .query((rs, n) -> new Observation.Action(rs.getString(1), ActionKind.valueOf(rs.getString(2)),
                        ActionStatus.valueOf(rs.getString(3)), rs.getString(4), rs.getString(5)))
                .list();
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
