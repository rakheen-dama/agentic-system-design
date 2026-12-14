package com.agenticsystemdesign.incidentinvestigationagent.tools;

import com.agenticsystemdesign.incidentinvestigationagent.evidence.EvidenceStore;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ToolCall;
import com.agenticsystemdesign.incidentinvestigationagent.support.IncidentTestSupport;
import com.agenticsystemdesign.incidentinvestigationagent.world.Realm;
import com.agenticsystemdesign.incidentinvestigationagent.world.StartedIncident;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * For the tool tests: an incident in the world and an investigation of it, without running its workflow (the tools
 * are the subject, not the loop). Calls go through the {@link ToolRunner} exactly as the lead's would.
 */
public abstract class ToolTestSupport extends IncidentTestSupport {

    private static final AtomicInteger CALLS = new AtomicInteger();

    @Autowired protected ToolRunner tools;
    @Autowired protected EvidenceStore evidence;
    @Autowired private TransactionTemplate tx;

    /** Starts the scenario in the live world at the clock's now; returns the lead's context in a new investigation. */
    protected ToolContext investigate(String scenario) {
        return investigate(scenario, Realm.LIVE);
    }

    protected ToolContext investigate(String scenario, String realm) {
        StartedIncident incident = world.startIncident(scenario, now(), realm);
        return openInvestigation(incident.service(), incident.alertAt(), new Realm(realm, null));
    }

    /** An investigation row (and its alert) for an incident already in the world. */
    protected ToolContext openInvestigation(String service, Instant alertAt, Realm realm) {
        String id = tx.execute(status -> {
            String inv = "inv-" + jdbc.sql("select nextval('investigation_seq')").query(Long.class).single();
            jdbc.sql("""
                            insert into investigations (id, primary_alert_id, service, realm, version, slack_channel)
                            values (:id, :alert, :service, :realm, 'scripted', '#inc-test')""")
                    .param("id", inv).param("alert", "alrt-" + inv).param("service", service)
                    .param("realm", realm.id()).update();
            jdbc.sql("""
                            insert into alerts (alert_id, service, triggered_at, summary, slack_channel,
                                                investigation_id, payload)
                            values (:alert, :service, :at, 'test alert', '#inc-test', :id, '{}')""")
                    .param("alert", "alrt-" + inv).param("service", service).param("at", Timestamp.from(alertAt))
                    .param("id", inv).update();
            return inv;
        });
        return new ToolContext(id, "lead", AuthorKind.LEAD, realm, alertAt);
    }

    protected ToolOutcome call(ToolContext ctx, String tool, String argumentsJson) {
        return tools.run(ctx, new ToolCall("call-" + CALLS.incrementAndGet(), tool, argumentsJson));
    }

    protected static ToolContext as(ToolContext ctx, String author, AuthorKind kind) {
        return new ToolContext(ctx.investigationId(), author, kind, ctx.realm(), ctx.alertAt());
    }
}
