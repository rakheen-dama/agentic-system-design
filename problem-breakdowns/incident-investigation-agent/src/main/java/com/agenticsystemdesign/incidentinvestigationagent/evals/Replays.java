package com.agenticsystemdesign.incidentinvestigationagent.evals;

import com.agenticsystemdesign.incidentinvestigationagent.AgentProperties;
import com.agenticsystemdesign.incidentinvestigationagent.evals.EvalCase.Origin;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.BudgetLedger;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.InvestigationRecords;
import com.agenticsystemdesign.incidentinvestigationagent.world.StartedIncident;
import com.agenticsystemdesign.incidentinvestigationagent.world.World;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Freezes a case and starts investigations of it. The no-hindsight guarantee is structural: the case realm is a
 * snapshot cut at the case's cutoff, so the fix commit, the revert and the postmortem don't exist there (not
 * "filtered out": absent), and the investigation's clock ({@code as_of}) stops at the same cutoff, so notes written
 * later are invisible too.
 * <ul>
 *   <li>A seeded case is materialised with its post-incident rows into a staging realm, cut into the case realm, and
 *       the staging realm is dropped. Its alert is at a fixed instant in the past, so no note from a live
 *       investigation can predate the cutoff.</li>
 *   <li>A case from feedback was cut when it was promoted (the preserved window of a real investigation); its alert
 *       is that investigation's.</li>
 * </ul>
 * Replays post to their own channel, never to responders'.
 */
@Component
public class Replays {

    /** When every seeded case's alert fires. */
    public static final Instant SEEDED_ALERT = Instant.parse("2026-01-05T09:00:00Z");
    static final String CHANNEL = "#eval-replays";

    /** The alert a replay starts from. */
    public record ReplayAlert(Instant alertAt, String service, String metric, String summary) { }

    private final World world;
    private final JdbcClient jdbc;
    private final InvestigationRecords records;
    private final BudgetLedger budgets;
    private final JsonMapper json;
    private final AgentProperties properties;

    Replays(World world, JdbcClient jdbc, InvestigationRecords records, BudgetLedger budgets, JsonMapper json,
            AgentProperties properties) {
        this.world = world;
        this.jdbc = jdbc;
        this.records = records;
        this.budgets = budgets;
        this.json = json;
        this.properties = properties;
    }

    /** Makes the case realm (seeded cases; again each run, deterministically) and returns the case's alert. */
    public ReplayAlert prepare(EvalCase c) {
        if (c.origin() == Origin.FEEDBACK) {
            var source = records.investigation(c.sourceInvestigation());
            return new ReplayAlert(source.alertAt(), source.service(), source.metric(), source.alertSummary());
        }
        String staging = "staging-" + c.caseId();
        world.dropRealm(staging);
        StartedIncident incident = world.startIncident(c.scenario(), SEEDED_ALERT, staging);
        world.resolveIncident(staging, c.scenario()); // the fix, the revert, the postmortem: then cut them off
        world.snapshot(staging, c.realm(), cutoff(c, SEEDED_ALERT));
        world.dropRealm(staging);
        return new ReplayAlert(SEEDED_ALERT, incident.service(), incident.metric(), incident.summary());
    }

    /**
     * Inserts a QUEUED investigation of the case: its realm, its clock at the cutoff, the version frozen. Joins the
     * caller's transaction; the caller starts the workflow after it commits.
     */
    public String create(EvalCase c, ReplayAlert alert, String version, String alertId) {
        String id = "inv-" + jdbc.sql("select nextval('investigation_seq')").query(Long.class).single();
        jdbc.sql("""
                        insert into investigations (id, primary_alert_id, service, realm, as_of, version, slack_channel)
                        values (:id, :alert, :service, :realm, :asOf, :version, :channel)""")
                .param("id", id).param("alert", alertId).param("service", alert.service()).param("realm", c.realm())
                .param("asOf", Timestamp.from(cutoff(c, alert.alertAt()))).param("version", version)
                .param("channel", CHANNEL).update();
        jdbc.sql("""
                        insert into alerts (alert_id, service, metric, triggered_at, summary, slack_channel,
                                            investigation_id, payload)
                        values (:alert, :service, :metric, :at, :summary, :channel, :id, cast(:payload as jsonb))""")
                .param("alert", alertId).param("service", alert.service()).param("metric", alert.metric())
                .param("at", Timestamp.from(alert.alertAt())).param("summary", alert.summary())
                .param("channel", CHANNEL).param("id", id)
                .param("payload", json.writeValueAsString(java.util.Map.of("replay_of", c.caseId()))).update();
        budgets.open(id, properties.limits().budgetUsd(), properties.limits().maxModelCalls());
        return id;
    }

    static Instant cutoff(EvalCase c, Instant alertAt) {
        return alertAt.plus(Duration.ofMinutes(c.cutoffOffsetMin()));
    }
}
