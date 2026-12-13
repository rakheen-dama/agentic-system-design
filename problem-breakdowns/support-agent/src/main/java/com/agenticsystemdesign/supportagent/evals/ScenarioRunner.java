package com.agenticsystemdesign.supportagent.evals;

import com.agenticsystemdesign.supportagent.cases.CaseEvent;
import com.agenticsystemdesign.supportagent.cases.CaseEventLog;
import com.agenticsystemdesign.supportagent.cases.EventType;
import com.agenticsystemdesign.supportagent.commerce.CommerceFaults;
import com.agenticsystemdesign.supportagent.conversation.CaseCommands;
import com.agenticsystemdesign.supportagent.conversation.CaseWorkflow.CaseControl;
import com.agenticsystemdesign.supportagent.evals.Observation.CommerceRefund;
import com.agenticsystemdesign.supportagent.evals.Observation.Moment;
import com.agenticsystemdesign.supportagent.evals.Scenario.Step;
import com.agenticsystemdesign.supportagent.gateway.BudgetLedger;
import com.agenticsystemdesign.supportagent.resolution.ActionStatus;
import com.agenticsystemdesign.supportagent.resolution.ActionView;
import com.agenticsystemdesign.supportagent.resolution.Resolution;
import com.agenticsystemdesign.supportagent.world.World;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Replays one scenario in the sandbox, the lesson's "test refund outcomes in a sandbox": a fresh customer with an
 * untouched copy of the world, the real case workflow and services, a simulated customer who says the scenario's
 * lines, files its evidence and confirms only the cards it was told to. Then it reads what happened from the systems
 * of record (commerce, actions, the case's events), never from the agent's words.
 */
@Component
public class ScenarioRunner {

    private static final Logger log = LoggerFactory.getLogger("evals");

    /** How long a case must stay still (no new events, nothing running) to count as waiting for the customer. */
    private final Duration quiet;
    /** The most one scenario may take; past it the run is graded as unfinished. */
    private final Duration timeout;

    private final World world;
    private final CaseCommands commands;
    private final CaseEventLog events;
    private final Resolution resolution;
    private final CommerceFaults faults;
    private final BudgetLedger budgets;
    private final JdbcClient jdbc;

    ScenarioRunner(World world, CaseCommands commands, CaseEventLog events, Resolution resolution,
                   CommerceFaults faults, BudgetLedger budgets, JdbcClient jdbc,
                   com.agenticsystemdesign.supportagent.AgentProperties props) {
        this.world = world;
        this.commands = commands;
        this.events = events;
        this.resolution = resolution;
        this.faults = faults;
        this.budgets = budgets;
        this.jdbc = jdbc;
        boolean scripted = "scripted".equals(props.model().provider());
        this.quiet = scripted ? Duration.ofMillis(600) : Duration.ofSeconds(3);
        this.timeout = scripted ? Duration.ofSeconds(60) : Duration.ofMinutes(6);
    }

    /** What one replay produced, for the grader and the report. */
    public record Replay(String customerId, String caseId, Observation observation, double costUsd) { }

    public Replay replay(Scenario scenario) {
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        String customer = "eval-" + suffix;
        world.installCustomer(customer, "Eval " + scenario.id(), "US", suffix, true);
        Instant deadline = Instant.now().plus(timeout);
        String caseId = null;
        boolean finished = true;
        try {
            for (Step step : scenario.steps()) {
                if (step.loseResponses() != null) {
                    faults.loseNextResponses(step.loseResponses());
                } else if (step.evidence() != null) {
                    var e = step.evidence();
                    commands.fileEvidence(customer, caseId, "E-" + UUID.randomUUID().toString().substring(0, 8),
                            World.id(e.order(), suffix), World.id(e.item(), suffix), e.text());
                } else if (step.say() != null) {
                    caseId = commands.postCustomerMessage(customer, caseId, UUID.randomUUID().toString(),
                            step.say()).caseId();
                    finished &= settle(scenario, caseId, suffix, customer, deadline);
                }
            }
        } catch (RuntimeException e) {
            log.warn("scenario {} stopped: {}", scenario.id(), e.getMessage());
            finished = false;
        } finally {
            faults.clear();
        }
        Observation o = observe(caseId, customer, suffix, finished);
        double cost = caseId == null ? 0 : budgets.spent(caseId).doubleValue();
        return new Replay(customer, caseId, o, cost);
    }

    /**
     * Waits until the case is still, answering refund cards as the simulated customer would: confirm the ones the
     * scenario lists (same item and amount), decline the rest. Returns false if the deadline passed first.
     */
    private boolean settle(Scenario scenario, String caseId, String suffix, String customer, Instant deadline) {
        Set<String> answered = new HashSet<>();
        while (Instant.now().isBefore(deadline)) {
            if (!still(caseId, deadline)) {
                return false;
            }
            List<ActionView> waiting = resolution.forCase(caseId).stream()
                    .filter(a -> a.status() == ActionStatus.AWAITING_CONFIRMATION && answered.add(a.actionId()))
                    .toList();
            if (waiting.isEmpty()) {
                return true;
            }
            for (ActionView a : waiting) {
                boolean accept = scenario.confirms().stream().anyMatch(r ->
                        World.id(r.item(), suffix).equals(a.itemId()) && same(r.amount(), a.amountUsd()));
                commands.confirm(customer, caseId, a.actionId(), a.bindingHash(), accept);
            }
        }
        return false;
    }

    /** No new events for {@link #quiet}, no turn running and no action in flight. */
    private boolean still(String caseId, Instant deadline) {
        long lastSeq = -1;
        Instant quietSince = Instant.now();
        while (Instant.now().isBefore(deadline)) {
            long seq = lastSeq(caseId);
            CaseControl control = commands.control(caseId);
            boolean busy = control.turnRunning() || !control.actionsInFlight().isEmpty();
            if (seq != lastSeq || busy) {
                lastSeq = seq;
                quietSince = Instant.now();
            } else if (Duration.between(quietSince, Instant.now()).compareTo(quiet) >= 0) {
                return true;
            }
            sleep(150);
        }
        return false;
    }

    private Observation observe(String caseId, String customer, String suffix, boolean finished) {
        List<CommerceRefund> refunds = jdbc.sql("""
                        select r.item_id, r.amount_usd, r.status from commerce.refunds r
                        join commerce.orders o on o.order_id = r.order_id
                        where o.customer_id = :c order by r.created_at""")
                .param("c", customer)
                .query((rs, n) -> new CommerceRefund(base(rs.getString("item_id"), suffix),
                        rs.getBigDecimal("amount_usd"), rs.getString("status")))
                .list();
        if (caseId == null) {
            return new Observation(refunds, List.of(), false, List.of(), finished);
        }
        List<String> held = resolution.forCase(caseId).stream()
                .filter(a -> a.status() == ActionStatus.AWAITING_REP_APPROVAL)
                .map(a -> base(a.itemId(), suffix)).toList();
        List<Moment> timeline = new ArrayList<>();
        boolean reachedPerson = false;
        for (CaseEvent e : events.after(caseId, 0, false)) {
            var p = e.payload();
            if (e.type() == EventType.AGENT_MESSAGE) {
                timeline.add(new Moment(e.seq(), "agent", p.path("text").asString(""), null, null));
            } else if (e.type() == EventType.ACTION_UPDATED) {
                timeline.add(new Moment(e.seq(), "action", null, base(p.path("item_id").asString(""), suffix),
                        p.path("status").asString("")));
            } else if (e.type() == EventType.OWNER_CHANGED) {
                reachedPerson |= !"AI".equals(p.path("owner").asString("AI"));
            }
        }
        return new Observation(refunds, held, reachedPerson, timeline, finished);
    }

    private long lastSeq(String caseId) {
        return jdbc.sql("select last_seq from cases where case_id = :c").param("c", caseId).query(Long.class).single();
    }

    /** I-1001-1-ab12cd back to the world's I-1001-1. */
    private static String base(String id, String suffix) {
        return id.endsWith("-" + suffix) ? id.substring(0, id.length() - suffix.length() - 1) : id;
    }

    private static boolean same(BigDecimal a, BigDecimal b) {
        return a != null && b != null && a.compareTo(b) == 0;
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
