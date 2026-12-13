package com.agenticsystemdesign.rag.source;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * A stand-in for the company wiki, in its own table. The wiki owns {@code revision}: every write bumps it in the
 * same UPDATE that changes the row ({@code revision = revision + 1 ... RETURNING revision}), so revisions are
 * monotonic whatever order writes arrive in. Each write then sends a webhook through the {@link ChangeFeed}.
 */
@Component
public class JdbcSourceWiki implements SourceWiki {

    private final JdbcClient jdbc;
    private final ChangeFeed feed;

    public JdbcSourceWiki(JdbcClient jdbc, ChangeFeed feed) {
        this.jdbc = jdbc;
        this.feed = feed;
    }

    @Override
    public Optional<SourceDocument> latest(String docId) {
        return jdbc.sql("SELECT * FROM source_documents WHERE doc_id = ?").param(docId)
                .query(JdbcSourceWiki::document).optional();
    }

    @Override
    public List<String> docIds() {
        return jdbc.sql("SELECT doc_id FROM source_documents ORDER BY doc_id").query(String.class).list();
    }

    /** A new document at revision 1. */
    public long create(String docId, String title, String kind, Set<String> groups, boolean contextualize,
                       String body) {
        if (!insertIfAbsent(new SourceDocument(docId, 1, title, kind, groups, contextualize, body, false))) {
            throw new IllegalArgumentException("document " + docId + " exists already");
        }
        feed.notify(docId);
        return 1;
    }

    public long editBody(String docId, String body) {
        return write(docId, "body = ?", body);
    }

    /** Sharing or unsharing: a new revision whose content hash is unchanged. */
    public long setGroups(String docId, Set<String> groups) {
        return write(docId, "groups = ?", groups.stream().sorted().toArray(String[]::new));
    }

    public long retire(String docId) {
        return write(docId, "retired = true", null);
    }

    private long write(String docId, String change, Object value) {
        var sql = jdbc.sql("UPDATE source_documents SET " + change + ", revision = revision + 1, updated_at = now()"
                + " WHERE doc_id = ? AND NOT retired RETURNING revision");
        var statement = value == null ? sql.param(docId) : sql.param(value).param(docId);
        long revision = statement.query(Long.class).optional()
                .orElseThrow(() -> new NoSuchElementException("no live document " + docId));
        feed.notify(docId);
        return revision;
    }

    /** A bulk import (the corpus seed): no webhook; the seeding sweep indexes what it inserted. */
    boolean insertIfAbsent(SourceDocument d) {
        return jdbc.sql("""
                        INSERT INTO source_documents (doc_id, revision, title, kind, groups, contextualize, body)
                        VALUES (?, ?, ?, ?, ?, ?, ?) ON CONFLICT (doc_id) DO NOTHING""")
                .params(d.docId(), d.revision(), d.title(), d.kind(),
                        d.groups().stream().sorted().toArray(String[]::new), d.contextualize(), d.body())
                .update() == 1;
    }

    private static SourceDocument document(ResultSet rs, int row) throws SQLException {
        Array groups = rs.getArray("groups");
        return new SourceDocument(rs.getString("doc_id"), rs.getLong("revision"), rs.getString("title"),
                rs.getString("kind"), Set.of((String[]) groups.getArray()), rs.getBoolean("contextualize"),
                rs.getString("body"), rs.getBoolean("retired"));
    }
}
