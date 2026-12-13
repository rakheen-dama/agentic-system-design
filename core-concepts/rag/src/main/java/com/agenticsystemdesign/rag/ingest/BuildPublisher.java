package com.agenticsystemdesign.rag.ingest;

import com.agenticsystemdesign.rag.ingest.PublishDecision.Live;
import com.agenticsystemdesign.rag.ingest.PreparedBuild.Row;
import com.agenticsystemdesign.rag.source.SourceDocument;
import java.sql.Types;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The publish step of component 2: each change to what search serves is one short transaction that ends with a
 * compare-and-set on the {@code documents} row, so the index only ever moves forward.
 *
 * <ul>
 *   <li>A new build inserts its build, parents and chunks, moves {@code documents} to it only if the live revision
 *       is older ({@code WHERE documents.indexed_revision < EXCLUDED.indexed_revision}), replaces the readers and
 *       deletes the document's other builds. If the compare-and-set moves nothing, a newer revision is live: the
 *       transaction rolls back and the new build vanishes with it.</li>
 *   <li>A share moves {@code indexed_revision} and replaces the readers; the build and its chunks are untouched.</li>
 *   <li>A retirement leaves a tombstone ({@code build_id} null) at its revision, so no older build can come back,
 *       and deletes every build and reader row of the document.</li>
 * </ul>
 * Insert, compare-and-set and cleanup commit together: a crash leaves either the old build live or the new one,
 * never half of one, and search, which joins on {@code documents.build_id}, never sees an unpublished build.
 */
@Component
public class BuildPublisher {

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;

    public BuildPublisher(JdbcClient jdbc, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.tx = tx;
    }

    public Optional<Live> live(String docId) {
        return jdbc.sql("SELECT indexed_revision, build_id, content_hash FROM documents WHERE doc_id = ?")
                .param(docId)
                .query((rs, n) -> new Live(rs.getLong(1), rs.getObject(2, Long.class), rs.getString(3)))
                .optional();
    }

    /** @return the new build's id, or empty when a newer revision was already live (nothing was written) */
    public Optional<Long> publish(PreparedBuild build) {
        SourceDocument doc = build.doc();
        return tx.execute(status -> {
            long buildId = jdbc.sql("INSERT INTO builds (doc_id, revision, content_hash) VALUES (?, ?, ?) "
                            + "RETURNING build_id")
                    .params(doc.docId(), doc.revision(), doc.contentHash()).query(Long.class).single();
            insertRows(buildId, build);
            if (!moveForward(doc, buildId)) {
                status.setRollbackOnly();
                return Optional.<Long>empty();
            }
            replaceReaders(doc);
            jdbc.sql("DELETE FROM builds WHERE doc_id = ? AND build_id <> ?").params(doc.docId(), buildId).update();
            return Optional.of(buildId);
        });
    }

    /** @return false when the live row moved since the decision (a newer revision, or a different build) */
    public boolean shareOnly(SourceDocument doc, long liveBuildId) {
        return Boolean.TRUE.equals(tx.execute(status -> {
            int moved = jdbc.sql("""
                            UPDATE documents SET indexed_revision = ?, published_at = now()
                            WHERE doc_id = ? AND indexed_revision < ? AND build_id = ?""")
                    .params(doc.revision(), doc.docId(), doc.revision(), liveBuildId).update();
            if (moved == 1) {
                replaceReaders(doc);
            }
            return moved == 1;
        }));
    }

    /** @return false when a newer revision was already live */
    public boolean retire(SourceDocument doc) {
        return Boolean.TRUE.equals(tx.execute(status -> {
            if (!moveForward(doc, null)) {
                return false;
            }
            jdbc.sql("DELETE FROM doc_acl WHERE doc_id = ?").param(doc.docId()).update();
            jdbc.sql("DELETE FROM builds WHERE doc_id = ?").param(doc.docId()).update();
            return true;
        }));
    }

    /** The compare-and-set: create the row, or move it, only towards a higher revision. */
    private boolean moveForward(SourceDocument doc, Long buildId) {
        return jdbc.sql("""
                        INSERT INTO documents (doc_id, indexed_revision, build_id, content_hash, title, kind)
                        VALUES (:doc, :rev, :build, :hash, :title, :kind)
                        ON CONFLICT (doc_id) DO UPDATE SET indexed_revision = EXCLUDED.indexed_revision,
                            build_id = EXCLUDED.build_id, content_hash = EXCLUDED.content_hash,
                            title = EXCLUDED.title, kind = EXCLUDED.kind, published_at = now()
                        WHERE documents.indexed_revision < EXCLUDED.indexed_revision""")
                .param("doc", doc.docId()).param("rev", doc.revision()).param("build", buildId, Types.BIGINT)
                .param("hash", buildId == null ? null : doc.contentHash(), Types.VARCHAR)
                .param("title", doc.title()).param("kind", doc.kind())
                .update() == 1;
    }

    private void replaceReaders(SourceDocument doc) {
        jdbc.sql("DELETE FROM doc_acl WHERE doc_id = ?").param(doc.docId()).update();
        for (String group : doc.groups()) {
            jdbc.sql("INSERT INTO doc_acl (doc_id, group_name) VALUES (?, ?)").params(doc.docId(), group).update();
        }
    }

    private void insertRows(long buildId, PreparedBuild build) {
        for (ChunkPlan plan : build.plans()) {
            for (ParentSection p : plan.parents()) {
                jdbc.sql("INSERT INTO parents (build_id, scheme, ordinal, heading, text, tokens) "
                                + "VALUES (?, ?, ?, ?, ?, ?)")
                        .params(buildId, plan.scheme().key(), p.ordinal(), p.heading(), p.text(), p.tokens())
                        .update();
            }
        }
        for (Row r : build.rows()) {
            ChildChunk c = r.chunk();
            jdbc.sql("""
                            INSERT INTO chunks (build_id, doc_id, scheme, ordinal, parent_ordinal, title, heading,
                                                context, text, tokens, embedding_input_hash, embedding)
                            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS vector))""")
                    .params(buildId, build.doc().docId(), r.scheme().key(), c.ordinal(), c.parentOrdinal(),
                            build.doc().title(), c.heading(), r.context(), c.text(), c.tokens(), r.inputHash(),
                            Vectors.literal(r.embedding()))
                    .update();
        }
    }
}
