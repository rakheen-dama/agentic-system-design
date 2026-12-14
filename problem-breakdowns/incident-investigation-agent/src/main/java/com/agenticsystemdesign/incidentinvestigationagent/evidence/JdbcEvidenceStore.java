package com.agenticsystemdesign.incidentinvestigationagent.evidence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Evidence in {@code evidence}. The next seq is taken under the investigation row's lock, so parallel subagents
 * appending at once get 1, 2, 3 in some order and never the same number (the primary key would refuse a duplicate
 * anyway). A draft with a call key that was saved before gets that row back: the unique index on the key is the
 * backstop, the lock makes the lookup and the insert one step.
 */
@Component
public class JdbcEvidenceStore implements EvidenceStore {

    private static final String COLUMNS = """
            investigation_id, seq, author, tool, source, query::text, range_start, range_end, headline, body, link,
            truncated, unavailable, created_at""";

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;

    JdbcEvidenceStore(JdbcClient jdbc, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.tx = tx;
    }

    @Override
    public Evidence append(EvidenceDraft d) {
        return tx.execute(status -> {
            jdbc.sql("select id from investigations where id = :i for update").param("i", d.investigationId())
                    .query(String.class).optional()
                    .orElseThrow(() -> new IllegalArgumentException("no investigation " + d.investigationId()));
            if (d.callKey() != null) {
                Optional<Evidence> saved = jdbc.sql("select " + COLUMNS
                                + " from evidence where investigation_id = :i and call_key = :k")
                        .param("i", d.investigationId()).param("k", d.callKey())
                        .query(JdbcEvidenceStore::evidence).optional();
                if (saved.isPresent()) {
                    return saved.get();
                }
            }
            return jdbc.sql("""
                            insert into evidence (investigation_id, seq, author, tool, source, query, range_start,
                                                  range_end, headline, body, link, truncated, unavailable, call_key)
                            select :i, coalesce(max(seq), 0) + 1, :author, :tool, :source, cast(:query as jsonb),
                                   cast(:start as timestamptz), cast(:end as timestamptz), :headline, :body, :link,
                                   :truncated, :unavailable, :key
                            from evidence where investigation_id = :i
                            returning\s""" + COLUMNS)
                    .param("i", d.investigationId()).param("key", d.callKey())
                    .param("author", d.author()).param("tool", d.tool())
                    .param("source", d.source()).param("query", d.queryJson() == null ? "{}" : d.queryJson())
                    .param("start", ts(d.rangeStart())).param("end", ts(d.rangeEnd()))
                    .param("headline", d.headline()).param("body", d.body()).param("link", d.link())
                    .param("truncated", d.truncated()).param("unavailable", d.unavailable())
                    .query(JdbcEvidenceStore::evidence).single();
        });
    }

    @Override
    public Optional<Evidence> get(String investigationId, int seq) {
        return jdbc.sql("select " + COLUMNS + " from evidence where investigation_id = :i and seq = :s")
                .param("i", investigationId).param("s", seq).query(JdbcEvidenceStore::evidence).optional();
    }

    @Override
    public List<Evidence> list(String investigationId) {
        return jdbc.sql("select " + COLUMNS + " from evidence where investigation_id = :i order by seq")
                .param("i", investigationId).query(JdbcEvidenceStore::evidence).list();
    }

    @Override
    public void requireOwned(String investigationId, Collection<Integer> seqs) {
        if (seqs.isEmpty()) {
            return;
        }
        List<Integer> found = jdbc.sql("select seq from evidence where investigation_id = :i and seq in (:s)")
                .param("i", investigationId).param("s", List.copyOf(seqs)).query(Integer.class).list();
        List<Integer> missing = seqs.stream().filter(s -> !found.contains(s)).distinct().sorted().toList();
        if (!missing.isEmpty()) {
            throw new UnknownEvidenceException(investigationId, missing);
        }
    }

    private static Evidence evidence(ResultSet rs, int n) throws SQLException {
        return new Evidence(rs.getString(1), rs.getInt(2), rs.getString(3), rs.getString(4), rs.getString(5),
                rs.getString(6), instant(rs.getTimestamp(7)), instant(rs.getTimestamp(8)), rs.getString(9),
                rs.getString(10), rs.getString(11), rs.getBoolean(12), rs.getBoolean(13),
                instant(rs.getTimestamp(14)));
    }

    private static Instant instant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }

    private static Timestamp ts(Instant i) {
        return i == null ? null : Timestamp.from(i);
    }
}
