package com.agenticsystemdesign.supportagent.handoff;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The support platform's queue, faked over {@code support_tickets}. A wait estimate is given only once there is enough
 * history to make one (at least {@link #MIN_HISTORY} assignments): otherwise none, and the harness says so.
 */
@Component
class JdbcSupportPlatform implements SupportPlatform {

    static final int MIN_HISTORY = 5;

    private final JdbcClient jdbc;

    JdbcSupportPlatform(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional
    public QueueStatus enqueue(String caseId, String reason, String summary) {
        // The partial unique index (one open ticket per case) turns a second handoff into a lookup.
        jdbc.sql("""
                        insert into support_tickets (ticket_id, case_id, reason, summary, status)
                        values (:t, :c, :r, :s, 'QUEUED') on conflict do nothing""")
                .param("t", "T-" + UUID.randomUUID().toString().substring(0, 8)).param("c", caseId)
                .param("r", reason).param("s", summary).update();
        return status(caseId).orElseThrow();
    }

    @Override
    public Optional<QueueStatus> status(String caseId) {
        return jdbc.sql("""
                        select t.*, (select count(*) from support_tickets q
                                     where q.status = 'QUEUED' and q.queued_at <= t.queued_at) as position
                        from support_tickets t
                        where t.case_id = :c and t.status in ('QUEUED', 'ASSIGNED')""")
                .param("c", caseId)
                .query((rs, n) -> new QueueStatus(rs.getString("ticket_id"), rs.getString("status"),
                        "QUEUED".equals(rs.getString("status")) ? rs.getInt("position") : null,
                        "QUEUED".equals(rs.getString("status")) ? waitEstimate(rs.getInt("position")) : null,
                        rs.getString("rep_id")))
                .optional();
    }

    @Override
    @Transactional
    public QueueStatus assign(String caseId, String repId) {
        int updated = jdbc.sql("""
                        update support_tickets set status = 'ASSIGNED', rep_id = :rep, assigned_at = now()
                        where case_id = :c and status = 'QUEUED'""")
                .param("rep", repId).param("c", caseId).update();
        if (updated == 0 && status(caseId).isEmpty()) {
            // A rep took a case nobody queued (they saw it in the console): a ticket straight to ASSIGNED.
            jdbc.sql("""
                            insert into support_tickets (ticket_id, case_id, reason, summary, status, rep_id, assigned_at)
                            values (:t, :c, 'REP_INITIATED', 'Taken by a rep from the console.', 'ASSIGNED', :rep, now())""")
                    .param("t", "T-" + UUID.randomUUID().toString().substring(0, 8)).param("c", caseId)
                    .param("rep", repId).update();
        }
        return status(caseId).orElseThrow();
    }

    @Override
    public void release(String caseId, String repId) {
        jdbc.sql("""
                        update support_tickets set status = 'RELEASED', released_at = now()
                        where case_id = :c and status = 'ASSIGNED' and rep_id = :rep""")
                .param("c", caseId).param("rep", repId).update();
    }

    @Override
    public List<Ticket> queue() {
        return jdbc.sql("select * from support_tickets where status in ('QUEUED', 'ASSIGNED') order by queued_at")
                .query(JdbcSupportPlatform::ticket).list();
    }

    /** The median wait of recent assignments times the position, or null without enough history. */
    private Duration waitEstimate(int position) {
        List<Long> waits = jdbc.sql("""
                        select extract(epoch from assigned_at - queued_at)::bigint from support_tickets
                        where assigned_at is not null and reason <> 'REP_INITIATED'
                        order by assigned_at desc limit 20""")
                .query(Long.class).list();
        if (waits.size() < MIN_HISTORY) {
            return null;
        }
        long median = waits.stream().sorted().toList().get(waits.size() / 2);
        return Duration.ofSeconds(median * Math.max(1, position));
    }

    private static Ticket ticket(ResultSet rs, int n) throws SQLException {
        return new Ticket(rs.getString("ticket_id"), rs.getString("case_id"), rs.getString("reason"),
                rs.getString("summary"), rs.getString("status"), rs.getString("rep_id"),
                rs.getTimestamp("queued_at").toInstant());
    }
}
