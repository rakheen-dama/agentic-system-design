package com.agenticsystemdesign.incidentinvestigationagent.intake;

import com.agenticsystemdesign.incidentinvestigationagent.AgentProperties;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.BudgetLedger;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ModelGateway;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.InvestigationVersion;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Investigations;
import com.agenticsystemdesign.incidentinvestigationagent.world.Realm;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Turns an alert into an investigation. Guarantees:
 * <ul>
 *   <li><b>One investigation per alert id.</b> The alert's primary key is the dedupe: a retried webhook finds its
 *       row and gets the same investigation.</li>
 *   <li><b>Accepted means saved and started.</b> The alert, the investigation (QUEUED, version frozen) and its budget
 *       are written in one transaction, then the workflow is started; only then does the caller answer 202. If the
 *       start fails the caller answers 5xx and the sender retries: the retry finds the row, still QUEUED, and starts
 *       it again (an idempotent start).</li>
 * </ul>
 * Correlation (a related alert joining an open investigation) is WP-C's.
 */
@Component
public class Intake {

    /** @param created false when the alert id was seen before */
    public record Accepted(String investigationId, boolean created) { }

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final BudgetLedger budgets;
    private final Investigations investigations;
    private final AgentProperties properties;
    private final String version;

    Intake(JdbcClient jdbc, TransactionTemplate tx, BudgetLedger budgets, Investigations investigations,
           ModelGateway gateway, AgentProperties properties) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.budgets = budgets;
        this.investigations = investigations;
        this.properties = properties;
        this.version = new InvestigationVersion(gateway.profile(), properties.model().verifier()).toString();
    }

    public Accepted receive(AlertPayload alert, byte[] rawBody) {
        Accepted accepted = tx.execute(status -> {
            Optional<String> existing = investigationOf(alert.alertId());
            if (existing.isPresent()) {
                return new Accepted(existing.get(), false);
            }
            String id = "inv-" + jdbc.sql("select nextval('investigation_seq')").query(Long.class).single();
            jdbc.sql("""
                            insert into investigations (id, primary_alert_id, service, realm, version, slack_channel)
                            values (:id, :alert, :service, :realm, :version, :channel)""")
                    .param("id", id).param("alert", alert.alertId()).param("service", alert.service())
                    .param("realm", Realm.LIVE).param("version", version).param("channel", alert.slackChannel())
                    .update();
            int inserted = jdbc.sql("""
                            insert into alerts (alert_id, service, triggered_at, summary, source_url, slack_channel,
                                                investigation_id, payload)
                            values (:alert, :service, :at, :summary, :url, :channel, :id, cast(:payload as jsonb))
                            on conflict (alert_id) do nothing""")
                    .param("alert", alert.alertId()).param("service", alert.service())
                    .param("at", Timestamp.from(alert.triggeredAt())).param("summary", alert.summary())
                    .param("url", alert.sourceUrl()).param("channel", alert.slackChannel()).param("id", id)
                    .param("payload", new String(rawBody, StandardCharsets.UTF_8))
                    .update();
            if (inserted == 0) {
                status.setRollbackOnly(); // the same alert, at the same moment, from another request: it won
                return null;
            }
            budgets.open(id, properties.limits().budgetUsd(), properties.limits().maxModelCalls());
            return new Accepted(id, true);
        });
        if (accepted == null) {
            accepted = new Accepted(investigationOf(alert.alertId()).orElseThrow(), false);
        }
        if (stillQueued(accepted.investigationId())) {
            investigations.start(accepted.investigationId());
        }
        return accepted;
    }

    private Optional<String> investigationOf(String alertId) {
        return jdbc.sql("select investigation_id from alerts where alert_id = :a").param("a", alertId)
                .query(String.class).optional();
    }

    private boolean stillQueued(String investigationId) {
        return jdbc.sql("select status from investigations where id = :i").param("i", investigationId)
                .query(String.class).optional().map("QUEUED"::equals).orElse(false);
    }
}
