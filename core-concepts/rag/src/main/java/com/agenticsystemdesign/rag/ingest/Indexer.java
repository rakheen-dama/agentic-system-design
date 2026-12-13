package com.agenticsystemdesign.rag.ingest;

import com.agenticsystemdesign.rag.budget.RunBudget;
import com.agenticsystemdesign.rag.embed.Embedder;
import com.agenticsystemdesign.rag.ingest.PreparedBuild.Row;
import com.agenticsystemdesign.rag.source.SourceDocument;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Component 5: the slow, repeatable part of a build. Both schemes cut the document, structured chunks get their
 * context sentences, and every embedding input gets a vector from the embedding cache, keyed by (model, hash of
 * the input). An unchanged input is never embedded again: an edit to one section re-embeds only the inputs it
 * changed. The caches are keyed by content, so running this twice for the same content is harmless and cheap,
 * which is why it runs outside any transaction and a crash here loses nothing.
 */
@Component
public class Indexer {

    private final List<Chunker> chunkers;
    private final Contextualizer contextualizer;
    private final Embedder embedder;
    private final RunBudget budget;
    private final JdbcClient jdbc;

    public Indexer(List<Chunker> chunkers, Contextualizer contextualizer, Embedder embedder, RunBudget budget,
                   JdbcClient jdbc) {
        this.chunkers = chunkers;
        this.contextualizer = contextualizer;
        this.embedder = embedder;
        this.budget = budget;
        this.jdbc = jdbc;
    }

    public PreparedBuild prepare(SourceDocument doc) {
        String runId = "ingest:" + doc.docId() + ":" + doc.revision();
        budget.open(runId, null, null); // a document's ingest is one run: its context calls share one cap
        List<ChunkPlan> plans = new ArrayList<>();
        List<Pending> pending = new ArrayList<>();
        int contextsComputed = 0;
        int contextsReused = 0;
        int cachedTokens = 0;
        Map<String, String> inputs = new LinkedHashMap<>(); // hash -> text, each distinct input once
        for (Chunker chunker : chunkers) {
            ChunkPlan plan = chunker.split(doc);
            plans.add(plan);
            Map<Integer, String> contexts = Map.of();
            if (doc.contextualize() && plan.scheme() == Scheme.STRUCTURED) {
                var c = contextualizer.contextualize(runId, doc, plan.chunks());
                contexts = c.byChunk();
                contextsComputed += c.computed();
                contextsReused += c.reused();
                cachedTokens += c.cachedPromptTokens();
            }
            for (ChildChunk chunk : plan.chunks()) {
                String context = contexts.getOrDefault(chunk.ordinal(), "");
                EmbeddingInput input = EmbeddingInput.of(doc.title(), chunk.heading(), context, chunk.text(),
                        embedder::countTokens, embedder.maxInputTokens());
                inputs.put(input.hash(), input.text());
                pending.add(new Pending(plan.scheme(), chunk, context, input.hash()));
            }
        }
        Map<String, float[]> vectors = cachedVectors(inputs.keySet());
        int reused = vectors.size();
        inputs.forEach((hash, text) -> vectors.computeIfAbsent(hash, h -> embedAndStore(h, text)));
        List<Row> rows = pending.stream()
                .map(p -> new Row(p.scheme(), p.chunk(), p.context(), p.inputHash(), vectors.get(p.inputHash())))
                .toList();
        return new PreparedBuild(doc, plans, rows, new PreparedBuild.Work(inputs.size() - reused, reused,
                contextsComputed, contextsReused, cachedTokens));
    }

    private record Pending(Scheme scheme, ChildChunk chunk, String context, String inputHash) { }

    private Map<String, float[]> cachedVectors(Set<String> hashes) {
        Map<String, float[]> found = new HashMap<>();
        jdbc.sql("SELECT input_hash, embedding::text AS v FROM embedding_cache WHERE model = ? AND input_hash = ANY(?)")
                .params(embedder.modelId(), hashes.toArray(String[]::new))
                .query(rs -> {
                    found.put(rs.getString("input_hash"), Vectors.parse(rs.getString("v")));
                });
        return found;
    }

    private float[] embedAndStore(String hash, String text) {
        float[] vector = embedder.embedPassage(text);
        jdbc.sql("INSERT INTO embedding_cache VALUES (?, ?, CAST(? AS vector)) ON CONFLICT DO NOTHING")
                .params(embedder.modelId(), hash, Vectors.literal(vector)).update();
        return vector;
    }
}
