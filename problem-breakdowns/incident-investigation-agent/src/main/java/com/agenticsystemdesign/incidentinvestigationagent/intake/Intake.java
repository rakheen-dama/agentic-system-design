package com.agenticsystemdesign.incidentinvestigationagent.intake;

import com.agenticsystemdesign.incidentinvestigationagent.AgentProperties;
import com.agenticsystemdesign.incidentinvestigationagent.catalog.Catalog;
import com.agenticsystemdesign.incidentinvestigationagent.catalog.Relationship;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.BudgetLedger;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ModelGateway;
import com.agenticsystemdesign.incidentinvestigationagent.intake.AlertCorrelator.Candidate;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.InvestigationVersion;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Investigations;
import com.agenticsystemdesign.incidentinvestigationagent.world.World;
import io.temporal.client.WorkflowNotFoundException;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Turns an alert into an investigation. Guarantees:
 * <ul>
 *   <li><b>One investigation per alert id.</b> The alert's primary key is the dedupe: a retried webhook finds its
 *       row and gets the same investigation.</li>
 *   <li><b>A related alert joins the open investigation</b> ({@link AlertCorrelator}). Intake is serialised (a
 *       transaction-scoped advisory lock), so two related alerts arriving together can't both open one. Alerts
 *       arrive in the current live world ({@link World#currentLiveRealm()}).</li>
 *   <li><b>Accepted means saved and started.</b> The alert, the investigation (QUEUED, version frozen) and its budget
 *       are written in one transaction, then the workflow is started (or told about the joining alert); only then
 *       does the caller answer 202. If that fails the caller answers 5xx and the sender retries: the retry finds the
 *       row and starts or signals again (both idempotent: the workflow keeps attached alerts as a set). An alert
 *       whose investigation finished before the signal reached it is moved to a new investigation of its own.</li>
 * </ul>
 */
@Component
public class Intake {

    /** @param created false when the alert id was seen before or joined an open investigation */
    public record Accepted(String investigationId, boolean created) { }

    private record Saved(Accepted accepted, boolean primary) { }

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final BudgetLedger budgets;
    private final Investigations investigations;
    private final Catalog catalog;
    private final AgentProperties properties;
    private final AlertCorrelator correlator;
    private final String version;
    private final World world;
    private final DemoBudgets demoBudgets;

    Intake(JdbcClient jdbc, TransactionTemplate tx, BudgetLedger budgets, Investigations investigations,
           Catalog catalog, ModelGateway gateway, AgentProperties properties, World world, DemoBudgets demoBudgets) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.budgets = budgets;
        this.investigations = investigations;
        this.catalog = catalog;
        this.properties = properties;
        this.correlator = new AlertCorrelator(properties.intake().correlationWindow());
        this.version = new InvestigationVersion(gateway.profile(), properties.model().verifier()).toString();
        this.world = world;
        this.demoBudgets = demoBudgets;
    }

    public Accepted receive(AlertPayload alert, byte[] rawBody) {
        Saved saved = tx.execute(status -> {
            lockIntake();
            String realm = world.currentLiveRealm();
            Optional<String> existing = investigationOf(alert.alertId());
            if (existing.isPresent()) {
                return new Saved(new Accepted(existing.get(), false), isPrimary(alert.alertId()));
            }
            Optional<String> joined = correlator.match(
                    new AlertCorrelator.Alert(realm, alert.service(), alert.triggeredAt()),
                    neighbours(alert.service()), candidates(alert));
            String id = joined.orElseGet(() -> open(alert, realm));
            jdbc.sql("""
                            insert into alerts (alert_id, service, metric, triggered_at, summary, source_url,
                                                slack_channel, investigation_id, payload)
                            values (:alert, :service, :metric, :at, :summary, :url, :channel, :id,
                                    cast(:payload as jsonb))""")
                    .param("alert", alert.alertId()).param("service", alert.service()).param("metric", alert.metric())
                    .param("at", Timestamp.from(alert.triggeredAt())).param("summary", alert.summary())
                    .param("url", alert.sourceUrl()).param("channel", alert.slackChannel()).param("id", id)
                    .param("payload", new String(rawBody, StandardCharsets.UTF_8))
                    .update();
            return new Saved(new Accepted(id, joined.isEmpty()), joined.isEmpty());
        });
        String id = saved.accepted().investigationId();
        if (stillQueued(id)) {
            investigations.start(id);
        }
        if (!saved.primary()) {
            try {
                investigations.attachAlert(id, alert.alertId());
            } catch (WorkflowNotFoundException finished) {
                // It reported between the match and the signal: the alert gets an investigation of its own.
                Accepted own = reassign(alert, id);
                investigations.start(own.investigationId()); // accepted only once it started
                return own;
            }
        }
        return saved.accepted();
    }

    /**
     * Under the intake lock, once: the alert leaves the investigation that finished before it could join, for a new
     * one of its own (in the same realm) with the alert as its primary. A retry that finds it moved gets that one.
     */
    private Accepted reassign(AlertPayload alert, String finished) {
        return tx.execute(status -> {
            lockIntake();
            String current = investigationOf(alert.alertId()).orElseThrow();
            if (!current.equals(finished)) {
                return new Accepted(current, false);
            }
            String realm = jdbc.sql("select realm from investigations where id = :i").param("i", finished)
                    .query(String.class).single();
            String own = open(alert, realm);
            jdbc.sql("update alerts set investigation_id = :own where alert_id = :a")
                    .param("own", own).param("a", alert.alertId()).update();
            return new Accepted(own, true);
        });
    }

    /** Intake is serialised: a transaction-scoped advisory lock. */
    private void lockIntake() {
        jdbc.sql("select 1 from pg_advisory_xact_lock(hashtext('intake'))").query(Integer.class).single();
    }

    /**
     * A new investigation (QUEUED) with its budget (the configured cap, or a demo alert's smaller one); the alert row
     * is written by the caller.
     */
    private String open(AlertPayload alert, String realm) {
        String id = "inv-" + jdbc.sql("select nextval('investigation_seq')").query(Long.class).single();
        jdbc.sql("""
                        insert into investigations (id, primary_alert_id, service, realm, version, slack_channel)
                        values (:id, :alert, :service, :realm, :version, :channel)""")
                .param("id", id).param("alert", alert.alertId()).param("service", alert.service())
                .param("realm", realm).param("version", version).param("channel", alert.slackChannel())
                .update();
        budgets.open(id, demoBudgets.capFor(alert.alertId()).orElse(properties.limits().budgetUsd()),
                properties.limits().maxModelCalls());
        return id;
    }

    /** Investigations whose first alert fired within the window of this one. */
    private List<Candidate> candidates(AlertPayload alert) {
        return jdbc.sql("""
                        select i.id, i.realm, i.service, a.triggered_at, i.finished_at is not null
                        from investigations i join alerts a on a.alert_id = i.primary_alert_id
                        where a.triggered_at between :from and :to""")
                .param("from", Timestamp.from(alert.triggeredAt().minus(correlator.window())))
                .param("to", Timestamp.from(alert.triggeredAt().plus(correlator.window())))
                .query((rs, n) -> new Candidate(rs.getString(1), rs.getString(2), rs.getString(3),
                        rs.getTimestamp(4).toInstant(), rs.getBoolean(5)))
                .list();
    }

    private Set<String> neighbours(String service) {
        Set<String> near = new HashSet<>();
        catalog.dependencies(service).stream().map(Relationship::target).forEach(near::add);
        catalog.dependents(service).stream().map(Relationship::source).forEach(near::add);
        return near;
    }

    private Optional<String> investigationOf(String alertId) {
        return jdbc.sql("select investigation_id from alerts where alert_id = :a").param("a", alertId)
                .query(String.class).optional();
    }

    private boolean isPrimary(String alertId) {
        return jdbc.sql("select exists (select 1 from investigations where primary_alert_id = :a)")
                .param("a", alertId).query(Boolean.class).single();
    }

    private boolean stillQueued(String investigationId) {
        return jdbc.sql("select status from investigations where id = :i").param("i", investigationId)
                .query(String.class).optional().map("QUEUED"::equals).orElse(false);
    }
}
