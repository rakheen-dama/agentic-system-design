package com.agenticsystemdesign.supportagent.cases;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The {@code cases} table. Every read a customer can reach is scoped by {@code customer_id} in the SQL itself. */
@Component
class JdbcCaseStore implements CaseStore {

    private final JdbcClient jdbc;

    JdbcCaseStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public CaseRef openOrFind(String customerId, String firstClientMessageId) {
        String id = "C-" + UUID.randomUUID().toString().substring(0, 8);
        // The unique key (customer, first client message id) turns a retried first POST into a lookup.
        jdbc.sql("""
                        insert into cases (case_id, customer_id, first_client_message_id) values (:id, :c, :m)
                        on conflict (customer_id, first_client_message_id) do nothing""")
                .param("id", id).param("c", customerId).param("m", firstClientMessageId).update();
        return jdbc.sql("select * from cases where customer_id = :c and first_client_message_id = :m")
                .param("c", customerId).param("m", firstClientMessageId).query(JdbcCaseStore::row).single();
    }

    @Override
    public Optional<CaseRef> find(String caseId) {
        return jdbc.sql("select * from cases where case_id = :id").param("id", caseId)
                .query(JdbcCaseStore::row).optional();
    }

    @Override
    public Optional<CaseRef> findOwned(String caseId, String customerId) {
        return jdbc.sql("select * from cases where case_id = :id and customer_id = :c")
                .param("id", caseId).param("c", customerId).query(JdbcCaseStore::row).optional();
    }

    @Override
    public void setOwner(String caseId, Owner owner, String repId) {
        jdbc.sql("update cases set owner = :o, rep_id = :r where case_id = :id")
                .param("o", owner.name()).param("r", owner == Owner.REP ? repId : null).param("id", caseId)
                .update();
    }

    @Override
    public List<CaseRef> recentFor(String customerId, int limit) {
        return jdbc.sql("select * from cases where customer_id = :c order by created_at desc limit :n")
                .param("c", customerId).param("n", limit).query(JdbcCaseStore::row).list();
    }

    private static CaseRef row(ResultSet rs, int n) throws SQLException {
        return new CaseRef(rs.getString("case_id"), rs.getString("customer_id"), Owner.valueOf(rs.getString("owner")),
                rs.getString("rep_id"), rs.getString("status"), rs.getTimestamp("created_at").toInstant());
    }
}
