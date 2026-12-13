package com.agenticsystemdesign.rag.retrieve;

import com.agenticsystemdesign.rag.access.AccessScope;
import com.agenticsystemdesign.rag.ingest.Scheme;
import com.agenticsystemdesign.rag.retrieve.SearchOptions.Enrichment;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The SQL of component 8. Both searches filter in the WHERE clause, before anything is ranked:
 * <ul>
 *   <li>{@code JOIN documents d ON d.build_id = c.build_id}: only each document's live build. A build still being
 *       written, one replaced by a newer build, or a retired document (its {@code build_id} is null) has no row
 *       here;</li>
 *   <li>{@code EXISTS (... doc_acl ... = ANY(:groups))}: only documents one of the asker's groups may read, with
 *       the groups the directory gave them for this question.</li>
 * </ul>
 * Filtering after ranking would be the leak and the bug: a top 50 of everyone's chunks, then trimmed, can hand
 * the model nothing (every hit restricted) or, if a filter is forgotten, a passage the asker may not read.
 */
final class ChunkSearch {

    private static final String COLUMNS = """
            c.chunk_id, c.doc_id, d.indexed_revision, c.build_id, c.scheme, c.parent_ordinal, c.title, c.heading,
            c.text""";

    private static final String VISIBLE = """
            FROM chunks c JOIN documents d ON d.build_id = c.build_id
            WHERE c.scheme = :scheme
              AND EXISTS (SELECT 1 FROM doc_acl a WHERE a.doc_id = c.doc_id AND a.group_name = ANY(:groups))""";

    /**
     * BM25 (ParadeDB). {@code |||} matches any of the query's words after the field's tokenizer and stemmer, with no
     * query syntax, so user text can't change the query's shape. The enrichment picks the fields; matching any of
     * them gives one BM25 score per chunk.
     */
    List<Candidate> keyword(JdbcClient jdbc, AccessScope scope, String query, SearchOptions options) {
        String sql = "SELECT " + COLUMNS + "\n" + VISIBLE + "\n  AND (" + fields(options.enrichment()) + ")"
                + "\nORDER BY pdb.score(c.chunk_id) DESC, c.chunk_id LIMIT :n";
        return jdbc.sql(sql).param("q", query).param("scheme", options.scheme().key())
                .param("groups", scope.groupArray()).param("n", options.candidates())
                .query(ChunkSearch::candidate).list();
    }

    static String fields(Enrichment enrichment) {
        return switch (enrichment) {
            case NONE -> "c.text ||| :q";
            case HEADINGS -> "c.text ||| :q OR c.heading ||| :q OR c.title ||| :q";
            case CONTEXT -> "c.text ||| :q OR c.heading ||| :q OR c.title ||| :q OR c.context ||| :q";
        };
    }

    /** Nearest neighbours by cosine distance (bge vectors are unit length). */
    List<Candidate> vector(JdbcClient jdbc, AccessScope scope, float[] vector, SearchOptions options) {
        String sql = "SELECT " + COLUMNS + "\n" + VISIBLE + "\nORDER BY c.embedding <=> :v::vector LIMIT :n";
        return jdbc.sql(sql).param("v", Arrays.toString(vector)).param("scheme", options.scheme().key())
                .param("groups", scope.groupArray()).param("n", options.candidates())
                .query(ChunkSearch::candidate).list();
    }

    /** Parent texts for the keys, read in the same snapshot as the chunks that point at them. */
    Map<ParentKey, ParentKey.Text> parents(JdbcClient jdbc, Scheme scheme, Collection<ParentKey> keys) {
        Map<ParentKey, ParentKey.Text> texts = new HashMap<>();
        if (keys.isEmpty()) {
            return texts;
        }
        jdbc.sql("""
                        SELECT p.build_id, p.ordinal, p.heading, p.text
                        FROM parents p
                        JOIN unnest(:builds::bigint[], :ordinals::int[]) AS k(build_id, ordinal)
                          ON p.build_id = k.build_id AND p.ordinal = k.ordinal
                        WHERE p.scheme = :scheme""")
                .param("builds", keys.stream().map(ParentKey::buildId).toArray(Long[]::new))
                .param("ordinals", keys.stream().map(ParentKey::ordinal).toArray(Integer[]::new))
                .param("scheme", scheme.key())
                .query(rs -> {
                    texts.put(new ParentKey(rs.getLong("build_id"), scheme, rs.getInt("ordinal")),
                            new ParentKey.Text(rs.getString("heading"), rs.getString("text")));
                });
        return texts;
    }

    private static Candidate candidate(ResultSet rs, int row) throws SQLException {
        return new Candidate(rs.getLong("chunk_id"), rs.getString("doc_id"), rs.getLong("indexed_revision"),
                rs.getLong("build_id"), Scheme.of(rs.getString("scheme")), rs.getInt("parent_ordinal"),
                rs.getString("title"), rs.getString("heading"), rs.getString("text"), null, null, 0, null);
    }
}
