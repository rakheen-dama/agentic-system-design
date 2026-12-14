package com.agenticsystemdesign.incidentinvestigationagent.catalog;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Notes by Postgres full text ({@code notes.tsv}, GIN-indexed), filtered by service and by the investigation's clock.
 * The query's words are OR-ed ({@code websearch_to_tsquery} with {@code or}): an alert summary rarely uses a note's
 * exact words.
 */
@Component
public class JdbcNotes implements Notes {

    private final JdbcClient jdbc;

    JdbcNotes(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Note> find(String service, String text, Instant asOf, int k) {
        String orQuery = String.join(" or ", text.replaceAll("[^\\p{L}\\p{N}_ ]", " ").trim().split("\\s+"));
        return jdbc.sql("""
                        select id, service, symptoms, query_hint, explanation, investigation_id, created_at
                        from notes, websearch_to_tsquery('english', :q) q
                        where service = :s and created_at <= :asOf and tsv @@ q
                        order by ts_rank(tsv, q) desc, id
                        limit :k""")
                .param("q", orQuery).param("s", service).param("asOf", Timestamp.from(asOf)).param("k", k)
                .query((rs, n) -> new Note(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getTimestamp(7).toInstant()))
                .list();
    }
}
