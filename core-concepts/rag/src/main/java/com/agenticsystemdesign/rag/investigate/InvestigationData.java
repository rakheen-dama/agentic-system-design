package com.agenticsystemdesign.rag.investigate;

import com.agenticsystemdesign.rag.access.AccessScope;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * What the investigator's tools read: whole documents from the live index, and two live systems (stand-ins for
 * the deploy API and the payments delivery API, as tables).
 */
@Repository
class InvestigationData {

    record Section(String heading, String text) { }

    record Document(String docId, long revision, String title, List<Section> sections) { }

    record Deploy(String tag, String deployedAt, String health, String migration) { }

    record Delivery(String invoiceId, String charge, String event, String state, JsonNode attempts) { }

    private final JdbcClient jdbc;

    InvestigationData(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * The live build's parent sections of one document, if the scope may read it. The ACL is a join in the same
     * query, so there is no moment between "may they?" and "read it": a document they can't read and one that
     * doesn't exist look the same.
     */
    Optional<Document> readDocument(AccessScope scope, String docId) {
        record Row(long revision, String title, String heading, String text) { }
        List<Row> rows = jdbc.sql("""
                        SELECT d.indexed_revision, d.title, p.heading, p.text
                        FROM documents d
                        JOIN parents p ON p.build_id = d.build_id AND p.scheme = 'structured'
                        WHERE d.doc_id = ?
                          AND EXISTS (SELECT 1 FROM doc_acl a WHERE a.doc_id = d.doc_id AND a.group_name = ANY(?))
                        ORDER BY p.ordinal""")
                .params(docId, scope.groupArray())
                .query((rs, n) -> new Row(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4)))
                .list();
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new Document(docId, rows.getFirst().revision(), rows.getFirst().title(),
                rows.stream().map(r -> new Section(r.heading(), r.text())).toList()));
    }

    /** The service's most recent deploys, newest first. */
    List<Deploy> deploys(String service, int limit) {
        return jdbc.sql("""
                        SELECT tag, to_char(deployed_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI"Z"'), health, migration
                        FROM deploys WHERE service = ? ORDER BY deployed_at DESC LIMIT ?""")
                .params(service, limit)
                .query((rs, n) -> new Deploy(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)))
                .list();
    }

    Optional<Delivery> delivery(String invoiceId) {
        return jdbc.sql("SELECT invoice_id, charge, event, state, attempts::text FROM payment_deliveries "
                        + "WHERE invoice_id = ?")
                .param(invoiceId)
                .query((rs, n) -> new Delivery(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        JsonMapper.shared().readTree(rs.getString(5))))
                .optional();
    }
}
