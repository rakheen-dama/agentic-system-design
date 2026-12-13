package com.agenticsystemdesign.rag.retrieve;

import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.scoring.onnx.OnnxScoringModel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Component 9: a cross-encoder (cross-encoder/ms-marco-MiniLM-L6-v2, Apache-2.0) run in the JVM by ONNX Runtime.
 * The embedder read the question and each chunk apart and compared two vectors; a cross-encoder reads them
 * together, as one input, so it sees whether this passage answers this question. That is too slow for the whole
 * index (one model pass per pair) and fast enough for the 50 fused candidates.
 *
 * <p>Measured in WP0 on this corpus: the rollback runbook scored 2.23, a postmortem that repeats "ledger rollback"
 * 0.37, an unrelated doc -11.5 (logits: only the order matters), 183 ms for 3 pairs including the model load.
 * The model file isn't in the repo: {@code ./gradlew :core-concepts:rag:downloadReranker} fetches it, pinned and
 * checksummed.
 */
public class CrossEncoderReranker implements Reranker, AutoCloseable {

    private final OnnxScoringModel model;

    public CrossEncoderReranker(Path modelDir) {
        Path onnx = modelDir.resolve("model.onnx");
        Path tokenizer = modelDir.resolve("tokenizer.json");
        if (!Files.isRegularFile(onnx) || !Files.isRegularFile(tokenizer)) {
            throw new IllegalStateException("The cross-encoder reranker's files are missing from " + modelDir
                    + ". Run ./gradlew :core-concepts:rag:downloadReranker once, or set RAG_RERANKER=scripted"
                    + " (or none).");
        }
        this.model = new OnnxScoringModel(onnx.toString(), tokenizer.toString());
    }

    @Override
    public String id() {
        return "cross-encoder/ms-marco-MiniLM-L6-v2";
    }

    @Override
    public List<Candidate> rerank(String query, List<Candidate> candidates) {
        if (candidates.isEmpty()) {
            return List.of();
        }
        List<TextSegment> segments = candidates.stream()
                .map(c -> TextSegment.from(c.title() + " > " + c.heading() + "\n" + c.text())).toList();
        List<Double> scores = model.scoreAll(segments, query).content();
        List<Candidate> scored = new ArrayList<>();
        for (int i = 0; i < candidates.size(); i++) {
            scored.add(candidates.get(i).withRerankScore(scores.get(i)));
        }
        scored.sort(Comparator.comparingDouble(Candidate::rerankScore).reversed());
        return List.copyOf(scored);
    }

    @Override
    public void close() {
        model.close();
    }
}
