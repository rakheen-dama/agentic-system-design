package com.agenticsystemdesign.supportagent.cases;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The {@code evidence} table. */
@Component
class JdbcEvidenceStore implements EvidenceStore {

    private final JdbcClient jdbc;

    JdbcEvidenceStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Evidence file(String evidenceId, String caseId, String customerId, String orderId, String itemId,
                         String text) {
        jdbc.sql("""
                        insert into evidence (evidence_id, case_id, customer_id, order_id, item_id, text)
                        values (:id, :case, :c, :o, :i, :t) on conflict (evidence_id) do nothing""")
                .param("id", evidenceId).param("case", caseId).param("c", customerId).param("o", orderId)
                .param("i", itemId).param("t", text).update();
        return jdbc.sql("select * from evidence where evidence_id = :id and customer_id = :c")
                .param("id", evidenceId).param("c", customerId).query(JdbcEvidenceStore::row).single();
    }

    @Override
    public List<Evidence> forItem(String customerId, String orderId, String itemId) {
        return jdbc.sql("""
                        select * from evidence where customer_id = :c and order_id = :o and item_id = :i
                        order by created_at, evidence_id""")
                .param("c", customerId).param("o", orderId).param("i", itemId).query(JdbcEvidenceStore::row).list();
    }

    private static Evidence row(ResultSet rs, int n) throws SQLException {
        return new Evidence(rs.getString("evidence_id"), rs.getString("case_id"), rs.getString("customer_id"),
                rs.getString("order_id"), rs.getString("item_id"), rs.getString("text"),
                rs.getTimestamp("created_at").toInstant());
    }
}
