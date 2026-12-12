package com.agenticsystemdesign.contextengineering.memory;

import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The store's records about a case, kept apart from the conversation: what the customer reported on a form, what
 * the returns portal answered, whole tool outputs, and the case notes written at the end of a session. These are
 * the facts compaction must not lose and a summary must not contradict.
 */
public class CaseRecords {

    public record ReturnAttempt(long id, String sessionId, String orderId, String outcome, String rule,
                                String detail) {

        public String render() {
            return "Return attempt %d for %s: %s (%s). %s".formatted(id, orderId, outcome, rule, detail);
        }
    }

    public record CaseNote(long id, String customerId, String orderId, String caseRef, String goal,
                           String lastVerifiedStep, String unresolved, String writtenBy) {

        public String render() {
            return """
                    Earlier case %s (order %s):
                    - Customer's goal: %s
                    - Last verified step: %s
                    - Still open: %s
                    - The full conversation is available with lookup_case("%s").""".formatted(
                    caseRef, orderId, goal, lastVerifiedStep, unresolved, caseRef);
        }
    }

    public record Evidence(String id, String sessionId, String toolName, String content, int tokens) { }

    private final JdbcClient jdbc;

    public CaseRecords(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void recordReport(String sessionId, String customerId, String orderId, String kind, String details) {
        jdbc.sql("insert into customer_report (session_id, customer_id, order_id, kind, details) values (?, ?, ?, ?, ?)")
                .params(sessionId, customerId, orderId, kind, details).update();
    }

    /** Whether the customer confirmed on the store's return form that the item is unused and in its packaging. */
    public boolean hasUnusedConfirmation(String customerId, String orderId) {
        return jdbc.sql("""
                select count(*) from customer_report
                where customer_id = ? and order_id = ? and kind = 'UNUSED_IN_PACKAGING'""")
                .params(customerId, orderId).query(Integer.class).single() > 0;
    }

    /** Whether the store has a damage report on file for this order, from any session. */
    public boolean hasDamageReport(String customerId, String orderId) {
        return jdbc.sql("""
                select count(*) from customer_report
                where customer_id = ? and order_id = ? and kind = 'DAMAGED_ON_ARRIVAL'""")
                .params(customerId, orderId).query(Integer.class).single() > 0;
    }

    /** Orders with a damage report filed in this session. */
    public List<String> reportedIn(String sessionId) {
        return jdbc.sql("select distinct order_id from customer_report where session_id = ?").param(sessionId)
                .query(String.class).list();
    }

    /** The details of every damage report on file for an order. */
    public List<String> damageReports(String customerId, String orderId) {
        return jdbc.sql("""
                select details from customer_report
                where customer_id = ? and order_id = ? and kind = 'DAMAGED_ON_ARRIVAL' order by id""")
                .params(customerId, orderId).query(String.class).list();
    }

    /**
     * @param log the portal's processing log, or null when there is none
     * @throws org.springframework.dao.DuplicateKeyException for a second CREATED attempt on one order
     */
    public ReturnAttempt recordAttempt(String sessionId, String customerId, String orderId, String outcome,
                                       String rule, String detail, String log) {
        long id = jdbc.sql("""
                insert into return_attempt (session_id, customer_id, order_id, outcome, rule, detail, log)
                values (?, ?, ?, ?, ?, ?, ?) returning id""")
                .params(sessionId, customerId, orderId, outcome, rule, detail, log).query(Long.class).single();
        return new ReturnAttempt(id, sessionId, orderId, outcome, rule, detail);
    }

    /** The portal's log for an order's latest attempt, if that attempt has one. */
    public java.util.Optional<String> latestLog(String customerId, String orderId) {
        return jdbc.sql("""
                select log from return_attempt where customer_id = ? and order_id = ? order by id desc limit 1""")
                .params(customerId, orderId).query(String.class).optional();
    }

    public List<ReturnAttempt> attempts(String customerId) {
        return jdbc.sql("""
                select id, session_id, order_id, outcome, rule, detail from return_attempt
                where customer_id = ? order by id""").param(customerId)
                .query((rs, n) -> new ReturnAttempt(rs.getLong(1), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getString(5), rs.getString(6))).list();
    }

    /** Short ids are easy for a model to copy; on the rare collision, draw another. */
    public String saveEvidence(String sessionId, String toolName, String content, int tokens) {
        for (int attempt = 0; attempt < 5; attempt++) {
            String id = "E-" + UUID.randomUUID().toString().substring(0, 6);
            int inserted = jdbc.sql("insert into evidence (id, session_id, tool_name, content, tokens) "
                            + "values (?, ?, ?, ?, ?) on conflict (id) do nothing")
                    .params(id, sessionId, toolName, content, tokens).update();
            if (inserted == 1) {
                return id;
            }
        }
        throw new IllegalStateException("could not find a free evidence id");
    }

    public Evidence evidence(String id) {
        return jdbc.sql("select id, session_id, tool_name, content, tokens from evidence where id = ?")
                .param(id.trim())
                .query((rs, n) -> new Evidence(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getInt(5))).optional()
                .orElseThrow(() -> new NoSuchElementException("No evidence " + id));
    }

    public CaseNote saveNote(CaseNote note) {
        long id = jdbc.sql("""
                insert into case_note (customer_id, order_id, case_ref, goal, last_verified_step, unresolved, written_by)
                values (?, ?, ?, ?, ?, ?, ?) returning id""")
                .params(note.customerId(), note.orderId(), note.caseRef(), note.goal(), note.lastVerifiedStep(),
                        note.unresolved(), note.writtenBy()).query(Long.class).single();
        return new CaseNote(id, note.customerId(), note.orderId(), note.caseRef(), note.goal(),
                note.lastVerifiedStep(), note.unresolved(), note.writtenBy());
    }

    /** A customer's case notes, newest first. */
    public List<CaseNote> notes(String customerId) {
        return jdbc.sql("""
                select id, customer_id, order_id, case_ref, goal, last_verified_step, unresolved, written_by
                from case_note where customer_id = ? order by id desc""").param(customerId)
                .query((rs, n) -> new CaseNote(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8))).list();
    }

    /** Demo reset: forget every case. */
    public void clearAll() {
        jdbc.sql("truncate conversation_turn, support_session, customer_report, return_attempt, evidence, case_note restart identity")
                .update();
    }
}
