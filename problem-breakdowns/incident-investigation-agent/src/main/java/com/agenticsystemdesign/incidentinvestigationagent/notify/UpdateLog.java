package com.agenticsystemdesign.incidentinvestigationagent.notify;

import com.agenticsystemdesign.incidentinvestigationagent.notify.UpdatePolicy.Row;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The {@code updates} rows: written before anything is posted, then marked with the Slack ts. Citations go into
 * {@code update_evidence}, a composite foreign key on {@code evidence}: an update can cite only its investigation's
 * evidence.
 */
@Component
class UpdateLog {

    /** Where an investigation's updates go: the channel, and the thread once the first message started it. */
    record Thread(String channel, String threadTs) { }

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;

    UpdateLog(JdbcClient jdbc, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.tx = tx;
    }

    Optional<Row> latest(String inv) {
        return jdbc.sql("""
                        select seq, kind, findings_version, text, slack_ts, created_at from updates
                        where investigation_id = :i order by seq desc limit 1""")
                .param("i", inv)
                .query((rs, n) -> new Row(rs.getInt(1), rs.getString(2), rs.getInt(3), rs.getString(4),
                        rs.getString(5), rs.getTimestamp(6).toInstant()))
                .optional();
    }

    /** The newest message responders have seen (not a heartbeat), for the summarizer to say only what changed. */
    Optional<String> lastPosted(String inv) {
        return jdbc.sql("""
                        select text from updates where investigation_id = :i and slack_ts is not null
                          and kind <> 'HEARTBEAT' order by seq desc limit 1""")
                .param("i", inv).query(String.class).optional();
    }

    /** A new row with its citations, numbered under the investigation row's lock. */
    Row write(String inv, String kind, int findingsVersion, String text, List<Integer> evidence) {
        return tx.execute(status -> {
            jdbc.sql("select id from investigations where id = :i for update").param("i", inv)
                    .query(String.class).single();
            Row row = jdbc.sql("""
                            insert into updates (investigation_id, seq, kind, text, findings_version)
                            select :i, coalesce(max(seq), 0) + 1, :kind, :text, :v from updates
                            where investigation_id = :i
                            returning seq, kind, findings_version, text, slack_ts, created_at""")
                    .param("i", inv).param("kind", kind).param("text", text).param("v", findingsVersion)
                    .query((rs, n) -> new Row(rs.getInt(1), rs.getString(2), rs.getInt(3), rs.getString(4),
                            rs.getString(5), rs.getTimestamp(6).toInstant()))
                    .single();
            for (int ev : evidence) {
                jdbc.sql("insert into update_evidence (investigation_id, update_seq, evidence_seq) values (:i, :s, :e)")
                        .param("i", inv).param("s", row.seq()).param("e", ev).update();
            }
            return row;
        });
    }

    Thread thread(String inv) {
        return jdbc.sql("select slack_channel, slack_thread_ts from investigations where id = :i").param("i", inv)
                .query((rs, n) -> new Thread(rs.getString(1), rs.getString(2))).single();
    }

    /** Records the post; the first message's ts becomes the investigation's thread. */
    void posted(String inv, Row row, String ts) {
        tx.executeWithoutResult(status -> {
            jdbc.sql("""
                            update updates set slack_ts = :ts, posted_at = now()
                            where investigation_id = :i and seq = :s and slack_ts is null""")
                    .param("ts", ts).param("i", inv).param("s", row.seq()).update();
            if ("INITIAL".equals(row.kind())) {
                jdbc.sql("update investigations set slack_thread_ts = :ts where id = :i and slack_thread_ts is null")
                        .param("ts", ts).param("i", inv).update();
            }
        });
    }
}
