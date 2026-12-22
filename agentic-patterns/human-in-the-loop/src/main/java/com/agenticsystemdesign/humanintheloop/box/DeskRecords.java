package com.agenticsystemdesign.humanintheloop.box;

import com.agenticsystemdesign.humanintheloop.card.Decision;
import com.agenticsystemdesign.humanintheloop.card.Person;
import com.agenticsystemdesign.humanintheloop.card.Proposal;
import com.agenticsystemdesign.humanintheloop.desk.DeskSteps;
import com.agenticsystemdesign.humanintheloop.policy.Facts;
import com.agenticsystemdesign.humanintheloop.policy.Level;
import com.agenticsystemdesign.humanintheloop.policy.Mode;
import com.agenticsystemdesign.humanintheloop.policy.Verdict;
import com.agenticsystemdesign.humanintheloop.run.Run;
import com.agenticsystemdesign.humanintheloop.run.TraceEvent;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * What was proposed, decided and done, for people to read. The workflow decides; these rows follow it. Every write can be
 * repeated: a second one finds the first and changes nothing.
 */
@Component
public class DeskRecords implements DeskSteps.Records {

    private static final String VERSIONS = """
            select v.*, d.outcome, d.decided_by, d.reason as decision_reason, e.result
            from proposal_versions v
            left join decisions d using (proposal_id, version)
            left join executions e using (proposal_id, version)
            """;

    private final JdbcClient jdbc;
    private final JsonMapper json;

    DeskRecords(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public record RunRow(String id, String orderId, String message, Mode mode, String status, String reply, int calls,
                         double costUsd) { }

    /**
     * A version and what became of it.
     *
     * @param expiresAt null when nobody was asked
     * @param outcome   null while it is undecided
     * @param result    null unless this version ran
     */
    public record VersionRow(Proposal proposal, Instant expiresAt, Decision.Outcome outcome, String decidedBy,
                             String decisionReason, String result) {

        public boolean waits() {
            return expiresAt != null && outcome == null;
        }
    }

    public void start(String runId, String orderId, String message, Mode mode) {
        jdbc.sql("insert into runs (id, order_id, message, mode) values (:id, :order, :message, :mode)")
                .param("id", runId).param("order", orderId).param("message", message).param("mode", mode.name())
                .update();
    }

    @Override
    public void propose(Proposal p, Long expiresAt) {
        jdbc.sql("""
                insert into proposal_versions (proposal_id, version, run_id, action, params, facts, level, rule, made_by,
                                               reason, why, expires_at)
                values (:id, :version, :run, :action, cast(:params as jsonb), cast(:facts as jsonb), :level, :rule,
                        :madeBy, :reason, :why, :expiresAt)
                on conflict do nothing""")
                .param("id", p.id()).param("version", p.version()).param("run", p.runId()).param("action", p.action())
                .param("params", json.writeValueAsString(p.params())).param("facts", json.writeValueAsString(p.facts()))
                .param("level", p.verdict().level().name()).param("rule", p.verdict().rule())
                .param("madeBy", p.madeBy().name()).param("reason", p.reason()).param("why", p.why())
                .param("expiresAt", expiresAt == null ? null : new Timestamp(expiresAt)).update();
    }

    @Override
    public void decide(Decision d) {
        jdbc.sql("""
                insert into decisions (proposal_id, version, outcome, decided_by, reason)
                values (:id, :version, :outcome, :by, :reason) on conflict do nothing""")
                .param("id", d.proposalId()).param("version", d.version()).param("outcome", d.kind().outcome().name())
                .param("by", d.by().name()).param("reason", d.reason()).update();
    }

    @Override
    public void finish(String runId, boolean done, String reply) {
        jdbc.sql("update runs set status = :status, reply = :reply where id = :id")
                .param("status", done ? "DONE" : "STOPPED").param("reply", reply).param("id", runId).update();
    }

    /** What one turn used, totals and trace in one transaction. Not repeated: a turn has one attempt. */
    @Transactional
    public void used(Run run, int turn) {
        jdbc.sql("update runs set calls = calls + :calls, cost_usd = cost_usd + :cost where id = :id")
                .param("calls", run.totals().calls()).param("cost", run.totals().costUsd()).param("id", run.id())
                .update();
        int n = 0;
        for (TraceEvent event : run.trace()) {
            jdbc.sql("""
                    insert into run_events (run_id, event_key, kind, data, at)
                    values (:run, :key, :kind, cast(:data as jsonb), :at)""")
                    .param("run", run.id()).param("key", turn + "." + ++n).param("kind", event.kind())
                    .param("data", json.writeValueAsString(event.data())).param("at", Timestamp.from(event.at()))
                    .update();
        }
    }

    public Optional<RunRow> run(String id) {
        return jdbc.sql("select id, order_id, message, mode, status, reply, calls, cost_usd from runs where id = :id")
                .param("id", id).query(RunRow.class).optional();
    }

    public Optional<VersionRow> proposal(String proposalId, int version) {
        return jdbc.sql(VERSIONS + "where proposal_id = :id and version = :version")
                .param("id", proposalId).param("version", version).query(this::version).optional();
    }

    public List<VersionRow> proposals(String runId) {
        return jdbc.sql(VERSIONS + "where run_id = :run order by v.created_at").param("run", runId)
                .query(this::version).list();
    }

    /** Versions that ask and have no answer yet, oldest first. A card read here may have been answered since. */
    public List<VersionRow> openCards() {
        return jdbc.sql(VERSIONS + "where expires_at is not null and d.outcome is null order by v.created_at")
                .query(this::version).list();
    }

    public List<TraceEvent> events(String runId) {
        return jdbc.sql("select at, kind, data from run_events where run_id = :run order by at, event_key")
                .param("run", runId)
                .query((row, n) -> new TraceEvent(row.getTimestamp("at").toInstant(), row.getString("kind"),
                        json.readValue(row.getString("data"), new TypeReference<Map<String, Object>>() { })))
                .list();
    }

    /** People come back without their role: it was only needed while the version was being decided. */
    private VersionRow version(ResultSet row, int n) throws SQLException {
        Proposal proposal = new Proposal(row.getString("run_id"), row.getString("proposal_id"), row.getInt("version"),
                row.getString("action"),
                json.readValue(row.getString("params"), new TypeReference<Map<String, String>>() { }),
                json.readValue(row.getString("facts"), Facts.class),
                new Verdict(Level.valueOf(row.getString("level")), row.getString("rule")), row.getString("why"),
                new Person(row.getString("made_by"), null), row.getString("reason"));
        Timestamp expiresAt = row.getTimestamp("expires_at");
        String outcome = row.getString("outcome");
        return new VersionRow(proposal, expiresAt == null ? null : expiresAt.toInstant(),
                outcome == null ? null : Decision.Outcome.valueOf(outcome), row.getString("decided_by"),
                row.getString("decision_reason"), row.getString("result"));
    }
}
