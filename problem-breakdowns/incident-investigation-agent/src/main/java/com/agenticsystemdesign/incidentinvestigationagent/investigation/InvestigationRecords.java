package com.agenticsystemdesign.incidentinvestigationagent.investigation;

import com.agenticsystemdesign.incidentinvestigationagent.gateway.Message;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ToolCall;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Findings.Finding;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Findings.Lead;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.LeadAssignment;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.LeadResult;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.ProposalDraft;
import com.agenticsystemdesign.incidentinvestigationagent.world.Realm;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * The investigation's working records in Postgres: turns, findings, leads and proposals. Every citation is inserted
 * into a composite foreign key on {@code evidence}, so a record can only cite this investigation's evidence. A seq
 * shared by parallel authors (findings, proposals) is taken under the investigation row's lock, and each is saved
 * once per model call (keyed {@code <author>/<call id>}, like evidence), so a retried activity adds nothing.
 */
@Component
public class InvestigationRecords {

    /**
     * An investigation as intake saved it, with its first alert.
     *
     * @param metric the series the alert fired on, or null
     */
    public record Investigation(String id, String service, Realm realm, String version, String slackChannel,
                                Instant alertAt, String alertSummary, String metric, String sourceUrl) { }

    /** A {@code proposals} row, as the verifier reads it. */
    public record Proposal(int seq, String causeKind, String service, String changeId, String statement,
                           List<Integer> evidence, List<String> unresolved) { }

    private record Body(String key, String content, List<ToolCall> toolCalls, String toolCallId, String toolName,
                        List<Integer> evidence, Integer maskThrough, Message.Replay replay) { }

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final JsonMapper json;

    InvestigationRecords(JdbcClient jdbc, TransactionTemplate tx, JsonMapper json) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.json = json;
    }

    public Investigation investigation(String inv) {
        return jdbc.sql("""
                        select i.id, i.service, i.realm, i.as_of, i.version, i.slack_channel, a.triggered_at,
                               a.summary, a.metric, a.source_url
                        from investigations i join alerts a on a.alert_id = i.primary_alert_id where i.id = :i""")
                .param("i", inv)
                .query((rs, n) -> new Investigation(rs.getString(1), rs.getString(2), new Realm(rs.getString(3),
                        rs.getTimestamp(4) == null ? null : rs.getTimestamp(4).toInstant()), rs.getString(5),
                        rs.getString(6), rs.getTimestamp(7).toInstant(), rs.getString(8), rs.getString(9),
                        rs.getString(10)))
                .single();
    }

    // ── Turns ────────────────────────────────────────────────────────────────

    public List<Turn> turns(String inv, String author) {
        return jdbc.sql("select seq, kind, body::text from turns where investigation_id = :i and author = :a order by seq")
                .param("i", inv).param("a", author)
                .query((rs, n) -> {
                    Body b = json.readValue(rs.getString(3), Body.class);
                    return new Turn(rs.getInt(1), Message.Kind.valueOf(rs.getString(2)), b.key(), b.content(),
                            b.toolCalls(), b.toolCallId(), b.toolName(), b.evidence(), b.maskThrough(), b.replay());
                }).list();
    }

    /** Appends {@code turns} under {@code key}, once: a retried activity finds the key and appends nothing. */
    public void appendOnce(String inv, String author, String key, List<Turn> turns) {
        tx.executeWithoutResult(status -> {
            boolean saved = jdbc.sql("""
                            select exists (select 1 from turns
                                           where investigation_id = :i and author = :a and body->>'key' = :k)""")
                    .param("i", inv).param("a", author).param("k", key).query(Boolean.class).single();
            if (saved) {
                return;
            }
            for (Turn t : turns) {
                Body b = new Body(key, t.content(), t.toolCalls(), t.toolCallId(), t.toolName(), t.evidence(),
                        t.maskThrough(), t.replay());
                jdbc.sql("""
                                insert into turns (investigation_id, author, seq, kind, body)
                                select :i, :a, coalesce(max(seq), 0) + 1, :kind, cast(:body as jsonb)
                                from turns where investigation_id = :i and author = :a""")
                        .param("i", inv).param("a", author).param("kind", t.kind().name())
                        .param("body", json.writeValueAsString(b)).update();
            }
        });
    }

    public static Turn draft(Message.Kind kind, String content) {
        return new Turn(0, kind, null, content, null, null, null, null, null);
    }

    // ── Findings and leads ───────────────────────────────────────────────────

    /** Saves a finding once per call ({@code callKey}): a retried activity gets the first attempt's seq back. */
    public int insertFinding(String inv, String author, String callKey, String kind, String statement,
                             List<Integer> evidence) {
        return tx.execute(status -> {
            lock(inv);
            Optional<Integer> saved = savedSeq("findings", inv, callKey);
            if (saved.isPresent()) {
                return saved.get();
            }
            int seq = jdbc.sql("""
                            insert into findings (investigation_id, seq, author, kind, statement, call_key)
                            select :i, coalesce(max(seq), 0) + 1, :a, :k, :s, :key from findings
                            where investigation_id = :i
                            returning seq""")
                    .param("i", inv).param("a", author).param("k", kind).param("s", statement).param("key", callKey)
                    .query(Integer.class).single();
            cite("finding_evidence", "finding_seq", inv, seq, evidence);
            return seq;
        });
    }

    public void assignLead(LeadAssignment a) {
        jdbc.sql("""
                        insert into leads (investigation_id, lead_no, round, question, service)
                        values (:i, :n, :r, :q, :s) on conflict do nothing""")
                .param("i", a.investigationId()).param("n", a.leadNo()).param("r", a.round())
                .param("q", a.question()).param("s", a.service()).update();
    }

    /** Saves a lead's result once (a retry finds it no longer ASSIGNED). */
    public void closeLead(String inv, LeadResult r) {
        tx.executeWithoutResult(status -> {
            int updated = jdbc.sql("""
                            update leads set status = :st, statement = :s
                            where investigation_id = :i and lead_no = :n and status = 'ASSIGNED'""")
                    .param("st", r.status()).param("s", r.statement()).param("i", inv).param("n", r.leadNo())
                    .update();
            if (updated == 1) {
                cite("lead_evidence", "lead_no", inv, r.leadNo(), r.evidenceSeqs());
            }
        });
    }

    public Findings findings(String inv) {
        List<Finding> findings = jdbc.sql("""
                        select f.seq, f.kind, f.statement,
                               coalesce(array_agg(e.evidence_seq order by e.evidence_seq)
                                        filter (where e.evidence_seq is not null), '{}')
                        from findings f left join finding_evidence e
                          on e.investigation_id = f.investigation_id and e.finding_seq = f.seq
                        where f.investigation_id = :i group by f.seq, f.kind, f.statement order by f.seq""")
                .param("i", inv)
                .query((rs, n) -> new Finding(rs.getInt(1), rs.getString(2), rs.getString(3),
                        List.of((Integer[]) rs.getArray(4).getArray()))).list();
        List<Lead> leads = jdbc.sql("""
                        select l.lead_no, l.service, l.question, l.status, l.statement,
                               coalesce(array_agg(e.evidence_seq order by e.evidence_seq)
                                        filter (where e.evidence_seq is not null), '{}')
                        from leads l left join lead_evidence e
                          on e.investigation_id = l.investigation_id and e.lead_no = l.lead_no
                        where l.investigation_id = :i
                        group by l.lead_no, l.service, l.question, l.status, l.statement order by l.lead_no""")
                .param("i", inv)
                .query((rs, n) -> new Lead(rs.getInt(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), List.of((Integer[]) rs.getArray(6).getArray()))).list();
        return new Findings(findings, leads, headlines(inv));
    }

    public Map<Integer, String> headlines(String inv) {
        Map<Integer, String> headlines = new LinkedHashMap<>();
        jdbc.sql("select seq, headline from evidence where investigation_id = :i order by seq").param("i", inv)
                .query(rs -> {
                    headlines.put(rs.getInt(1), rs.getString(2));
                });
        return headlines;
    }

    // ── Proposals ────────────────────────────────────────────────────────────

    /** Saves a proposal once per call ({@code callKey}): a retried activity gets the first attempt's seq back. */
    public int insertProposal(ProposalDraft p, String callKey) {
        return tx.execute(status -> {
            lock(p.investigationId());
            Optional<Integer> saved = savedSeq("proposals", p.investigationId(), callKey);
            if (saved.isPresent()) {
                return saved.get();
            }
            int seq = jdbc.sql("""
                            insert into proposals (investigation_id, seq, author, cause_kind, service, change_id,
                                                   statement, unresolved, call_key)
                            select :i, coalesce(max(seq), 0) + 1, :author, :kind, :service, :change, :statement,
                                   cast(:unresolved as jsonb), :key
                            from proposals where investigation_id = :i
                            returning seq""")
                    .param("i", p.investigationId()).param("key", callKey)
                    .param("author", p.author()).param("kind", p.causeKind().name())
                    .param("service", p.service()).param("change", p.changeId()).param("statement", p.statement())
                    .param("unresolved", json.writeValueAsString(p.unresolved()))
                    .query(Integer.class).single();
            cite("proposal_evidence", "proposal_seq", p.investigationId(), seq, p.evidenceSeqs());
            return seq;
        });
    }

    public Optional<Proposal> proposal(String inv, int seq) {
        return jdbc.sql("""
                        select p.seq, p.cause_kind, p.service, p.change_id, p.statement, p.unresolved::text,
                               coalesce((select array_agg(e.evidence_seq order by e.evidence_seq) from proposal_evidence e
                                         where e.investigation_id = p.investigation_id and e.proposal_seq = p.seq), '{}')
                        from proposals p where p.investigation_id = :i and p.seq = :s""")
                .param("i", inv).param("s", seq)
                .query((rs, n) -> new Proposal(rs.getInt(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), List.of((Integer[]) rs.getArray(7).getArray()),
                        json.readValue(rs.getString(6), new TypeReference<List<String>>() { })))
                .optional();
    }

    /** The seq a call saved before, found under the investigation row's lock (the unique index is the backstop). */
    private Optional<Integer> savedSeq(String table, String inv, String callKey) {
        return jdbc.sql("select seq from " + table + " where investigation_id = :i and call_key = :k")
                .param("i", inv).param("k", callKey).query(Integer.class).optional();
    }

    private void lock(String inv) {
        jdbc.sql("select id from investigations where id = :i for update").param("i", inv).query(String.class).single();
    }

    /** Inserts the citations of one record; the composite foreign key refuses evidence of another investigation. */
    private void cite(String table, String column, String inv, int seq, List<Integer> evidence) {
        for (int ev : evidence.stream().distinct().toList()) {
            jdbc.sql("insert into " + table + " (investigation_id, " + column + ", evidence_seq) values (:i, :s, :e) "
                            + "on conflict do nothing")
                    .param("i", inv).param("s", seq).param("e", ev).update();
        }
    }
}
