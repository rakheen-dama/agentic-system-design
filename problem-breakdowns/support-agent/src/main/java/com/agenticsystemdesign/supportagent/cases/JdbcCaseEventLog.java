package com.agenticsystemdesign.supportagent.cases;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * The append-only event log of each case.
 *
 * <p>Why seq comes from {@code cases.last_seq} and not a sequence: a database sequence hands out numbers in the order
 * transactions <em>ask</em>, but they commit in any order, so a reader could see 7 before 6 commits and move its cursor
 * past 6 forever. Here the next number is taken with {@code UPDATE cases ... RETURNING}, which holds the case row's lock
 * until commit: the next writer of the same case waits, so seq order is commit order.
 */
@Component
class JdbcCaseEventLog implements CaseEventLog {

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final LiveStream live;
    private final TransactionTemplate tx;

    JdbcCaseEventLog(JdbcClient jdbc, JsonMapper json, LiveStream live, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.json = json;
        this.live = live;
        this.tx = tx;
    }

    @Override
    public CaseEvent append(EventDraft draft) {
        CaseEvent event = tx.execute(status -> {
            Optional<CaseEvent> existing = byDedupeKey(draft.caseId(), draft.dedupeKey());
            if (existing.isPresent()) {
                return existing.get(); // a retried append: the first one stands
            }
            long seq = jdbc.sql("update cases set last_seq = last_seq + 1 where case_id = :c returning last_seq")
                    .param("c", draft.caseId()).query(Long.class).single();
            jdbc.sql("""
                            insert into case_events (case_id, seq, type, author, visibility, dedupe_key, payload)
                            values (:c, :seq, :type, :author, :vis, :key, cast(:payload as jsonb))""")
                    .param("c", draft.caseId()).param("seq", seq).param("type", draft.type().wire())
                    .param("author", draft.author()).param("vis", draft.type().visibility().name())
                    .param("key", draft.dedupeKey()).param("payload", draft.payload().toString())
                    .update();
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        live.committed(draft.caseId(), seq); // wake streams only once it is visible to them
                    }
                });
            }
            return byDedupeKey(draft.caseId(), draft.dedupeKey()).orElseThrow();
        });
        return event;
    }

    @Override
    public List<CaseEvent> after(String caseId, long afterSeq, boolean includeInternal) {
        return jdbc.sql("""
                        select * from case_events
                        where case_id = :c and seq > :after and (:internal or visibility = 'CUSTOMER')
                        order by seq""")
                .param("c", caseId).param("after", afterSeq).param("internal", includeInternal)
                .query(this::row).list();
    }

    @Override
    public Optional<CaseEvent> latest(String caseId, EventType type) {
        return jdbc.sql("select * from case_events where case_id = :c and type = :t order by seq desc limit 1")
                .param("c", caseId).param("t", type.wire()).query(this::row).optional();
    }

    @Override
    public Optional<CaseEvent> byDedupeKey(String caseId, String dedupeKey) {
        return jdbc.sql("select * from case_events where case_id = :c and dedupe_key = :k")
                .param("c", caseId).param("k", dedupeKey).query(this::row).optional();
    }

    private CaseEvent row(ResultSet rs, int n) throws SQLException {
        return new CaseEvent(rs.getString("case_id"), rs.getLong("seq"), EventType.ofWire(rs.getString("type")),
                rs.getString("author"), json.readTree(rs.getString("payload")),
                rs.getTimestamp("created_at").toInstant());
    }
}
