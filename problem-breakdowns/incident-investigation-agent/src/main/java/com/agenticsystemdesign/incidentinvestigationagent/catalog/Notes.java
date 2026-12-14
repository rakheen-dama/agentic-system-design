package com.agenticsystemdesign.incidentinvestigationagent.catalog;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Notes from earlier investigations, by Postgres full text ({@code notes.tsv}, GIN-indexed). Guarantee: a search sees
 * only notes of the given service written at or before {@code asOf}, so a replay can't read the note its own incident
 * produced. The query's words are OR-ed ({@code websearch_to_tsquery} with {@code or}): an alert summary rarely uses
 * a note's exact words.
 */
@Component
public class Notes {

    private final JdbcClient jdbc;

    Notes(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** The {@code k} best full-text matches for {@code text} among the service's notes up to {@code asOf}. */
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
