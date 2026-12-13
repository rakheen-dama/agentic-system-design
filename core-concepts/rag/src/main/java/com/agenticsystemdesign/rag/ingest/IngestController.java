package com.agenticsystemdesign.rag.ingest;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The ingest side's demo endpoints: replay a webhook, force a sweep, and compare source with index. */
@RestController
@RequestMapping("/ingest")
class IngestController {

    private final Reconciler reconciler;
    private final JdbcClient jdbc;

    IngestController(Reconciler reconciler, JdbcClient jdbc) {
        this.reconciler = reconciler;
        this.jdbc = jdbc;
    }

    /** A webhook as the wiki sends it (or a replayed one): only a document id. Answers when it is reconciled. */
    @PostMapping("/webhook/{docId}")
    IngestReport webhook(@PathVariable String docId) {
        return reconciler.reconcile(docId);
    }

    @PostMapping("/sweep")
    List<IngestReport> sweep() {
        return reconciler.sweep();
    }

    record DocStatus(String docId, long sourceRevision, boolean retired, Long indexedRevision, Long buildId,
                     int structuredChunks, int fixedChunks, IngestReport lastReport) { }

    @GetMapping("/status")
    List<DocStatus> status() {
        return jdbc.sql("""
                        SELECT s.doc_id, s.revision, s.retired, d.indexed_revision, d.build_id,
                               count(c.chunk_id) FILTER (WHERE c.scheme = 'structured') AS structured,
                               count(c.chunk_id) FILTER (WHERE c.scheme = 'fixed') AS fixed
                        FROM source_documents s
                        LEFT JOIN documents d ON d.doc_id = s.doc_id
                        LEFT JOIN chunks c ON c.build_id = d.build_id
                        GROUP BY s.doc_id, s.revision, s.retired, d.indexed_revision, d.build_id
                        ORDER BY s.doc_id""")
                .query((rs, n) -> new DocStatus(rs.getString(1), rs.getLong(2), rs.getBoolean(3),
                        rs.getObject(4, Long.class), rs.getObject(5, Long.class), rs.getInt(6), rs.getInt(7),
                        reconciler.lastReport(rs.getString(1)).orElse(null)))
                .list();
    }
}
