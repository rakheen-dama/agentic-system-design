package com.agenticsystemdesign.rag.retrieve;

import com.agenticsystemdesign.rag.embed.Embedder;
import com.agenticsystemdesign.rag.source.SourceDocument;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.UnaryOperator;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * Writes the index the way the ingest package does (same tables, same shapes), from real corpus documents, so the
 * retrieval tests don't depend on the ingest: one STRUCTURED chunk per {@code ##} section (plus any text before
 * the first one), the whole document as parent 0, no context sentence, and real bge-small embeddings of
 * {@code title\nheading\ncontext\ntext}. Publishing and retiring follow the schema's comments: one transaction
 * inserts the new build's rows, moves {@code documents} forward, and deletes the old build's rows.
 */
public final class IndexFixture {

    /** Embeddings are pure functions of their input: share them across tests to keep the suite fast. */
    private static final Map<String, float[]> EMBEDDINGS = new ConcurrentHashMap<>();
    private static final YAMLMapper YAML = YAMLMapper.builder().build();

    private final JdbcClient jdbc;
    private final Embedder embedder;
    private final TransactionTemplate tx;

    public IndexFixture(JdbcClient jdbc, Embedder embedder, PlatformTransactionManager transactions) {
        this.jdbc = jdbc;
        this.embedder = embedder;
        this.tx = new TransactionTemplate(transactions);
    }

    /** Empties the index. */
    public void clear() {
        jdbc.sql("TRUNCATE chunks, parents, doc_acl, documents, builds CASCADE").update();
    }

    /** Publishes every corpus document. */
    public void publishCorpus() {
        corpusIds().forEach(this::publish);
    }

    public long publish(String docId) {
        return publish(docId, UnaryOperator.identity());
    }

    /** Publishes a new build of the document, its body edited first; returns the new build id. */
    public long publish(String docId, UnaryOperator<String> edit) {
        SourceDocument doc = read(docId);
        String body = edit.apply(doc.body());
        List<Section> sections = sections(body);
        return tx.execute(status -> {
            Long previous = liveBuild(docId);
            long revision = jdbc.sql("SELECT coalesce(max(indexed_revision), 0) + 1 FROM documents WHERE doc_id = ?")
                    .param(docId).query(Long.class).single();
            long build = jdbc.sql("INSERT INTO builds (doc_id, revision, content_hash) VALUES (?, ?, ?)"
                            + " RETURNING build_id").params(docId, revision, SourceDocument.sha256(body))
                    .query(Long.class).single();
            jdbc.sql("INSERT INTO parents (build_id, scheme, ordinal, heading, text, tokens)"
                            + " VALUES (?, 'structured', 0, ?, ?, ?)")
                    .params(build, doc.title(), body, embedder.countTokens(body)).update();
            for (int i = 0; i < sections.size(); i++) {
                Section s = sections.get(i);
                String heading = doc.title() + (s.heading().isEmpty() ? "" : " > " + s.heading());
                String input = doc.title() + "\n" + heading + "\n\n" + s.text(); // no context sentence
                jdbc.sql("""
                                INSERT INTO chunks (build_id, doc_id, scheme, ordinal, parent_ordinal, title, heading,
                                                    context, text, tokens, embedding_input_hash, embedding)
                                VALUES (?, ?, 'structured', ?, 0, ?, ?, '', ?, ?, ?, ?::vector)""")
                        .params(build, docId, i, doc.title(), heading, s.text(), embedder.countTokens(s.text()),
                                SourceDocument.sha256(input), Arrays.toString(embed(input)))
                        .update();
            }
            jdbc.sql("""
                            INSERT INTO documents (doc_id, indexed_revision, build_id, content_hash, title, kind)
                            VALUES (?, ?, ?, ?, ?, ?)
                            ON CONFLICT (doc_id) DO UPDATE SET indexed_revision = excluded.indexed_revision,
                                build_id = excluded.build_id, content_hash = excluded.content_hash,
                                published_at = now()
                            WHERE documents.indexed_revision < excluded.indexed_revision""")
                    .params(docId, revision, build, SourceDocument.sha256(body), doc.title(), doc.kind()).update();
            jdbc.sql("DELETE FROM doc_acl WHERE doc_id = ?").param(docId).update();
            doc.groups().forEach(g -> jdbc.sql("INSERT INTO doc_acl (doc_id, group_name) VALUES (?, ?)")
                    .params(docId, g).update());
            if (previous != null) {
                deleteBuildRows(previous);
            }
            return build;
        });
    }

    /** The document leaves the index: no live build, and its rows are gone. */
    public void retire(String docId) {
        tx.executeWithoutResult(status -> {
            Long previous = liveBuild(docId);
            jdbc.sql("UPDATE documents SET build_id = NULL, content_hash = NULL,"
                    + " indexed_revision = indexed_revision + 1 WHERE doc_id = ?").param(docId).update();
            if (previous != null) {
                deleteBuildRows(previous);
            }
        });
    }

    public Long liveBuild(String docId) {
        return jdbc.sql("SELECT build_id FROM documents WHERE doc_id = ?").param(docId).query(Long.class)
                .optional().orElse(null);
    }

    public long chunkCount() {
        return jdbc.sql("SELECT count(*) FROM chunks").query(Long.class).single();
    }

    public long maxChunkId() {
        return jdbc.sql("SELECT coalesce(max(chunk_id), 0) FROM chunks").query(Long.class).single();
    }

    private void deleteBuildRows(long build) {
        jdbc.sql("DELETE FROM chunks WHERE build_id = ?").param(build).update();
        jdbc.sql("DELETE FROM parents WHERE build_id = ?").param(build).update();
    }

    private float[] embed(String input) {
        return EMBEDDINGS.computeIfAbsent(input, embedder::embedPassage);
    }

    // ── Reading the corpus ─────────────────────────────────────────────────────────────────────────────────────

    record Section(String heading, String text) { }

    static List<Section> sections(String body) {
        List<Section> sections = new ArrayList<>();
        String heading = "";
        StringBuilder text = new StringBuilder();
        for (String line : body.split("\n", -1)) {
            if (line.startsWith("## ")) {
                add(sections, heading, text);
                heading = line.substring(3).strip();
                text.setLength(0);
            } else if (!line.startsWith("# ")) {
                text.append(line).append('\n');
            }
        }
        add(sections, heading, text);
        return sections;
    }

    private static void add(List<Section> sections, String heading, StringBuilder text) {
        if (!text.toString().isBlank()) {
            sections.add(new Section(heading, text.toString().strip()));
        }
    }

    static List<String> corpusIds() {
        try {
            Resource[] files = new PathMatchingResourcePatternResolver().getResources("classpath:corpus/*.md");
            return Arrays.stream(files).map(r -> r.getFilename().replace(".md", "")).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static SourceDocument read(String docId) {
        try (InputStream in = IndexFixture.class.getResourceAsStream("/corpus/" + docId + ".md")) {
            if (in == null) {
                throw new IllegalArgumentException("no corpus doc " + docId);
            }
            String file = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            int end = file.indexOf("\n---", 4);
            JsonNode meta = YAML.readTree(file.substring(4, end));
            List<String> groups = new ArrayList<>();
            meta.path("groups").forEach(g -> groups.add(g.asString()));
            return new SourceDocument(docId, 1, meta.path("title").asString(), meta.path("kind").asString(),
                    java.util.Set.copyOf(groups), meta.path("contextualize").asBoolean(false),
                    file.substring(end + 4).strip(), false);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
