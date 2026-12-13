package com.agenticsystemdesign.supportagent.policy;

import dev.langchain4j.model.embedding.onnx.bgesmallenv15.BgeSmallEnV15EmbeddingModel;
import org.springframework.stereotype.Component;

/**
 * BAAI's bge-small-en-v1.5 (384 dimensions, unit-length vectors, so cosine distance ranks them), run in the JVM by
 * ONNX Runtime from the model inside langchain4j's jar: no download, no API key, and Ollama keeps its one model.
 * Built in more depth (token limits, an embedding cache) in core-concepts/rag.
 *
 * <p>Passages and queries are embedded differently, as the model's authors recommend: a passage with its policy title
 * and heading (so "Refund without a return" knows it is about damaged items), a short query with an instruction in
 * front. A policy section is a few sentences, far below the model's 512-token input.
 */
@Component
class Embedder {

    /** From the model card (huggingface.co/BAAI/bge-small-en-v1.5), for short query to passage retrieval. */
    static final String QUERY_INSTRUCTION = "Represent this sentence for searching relevant passages: ";

    private final BgeSmallEnV15EmbeddingModel model = new BgeSmallEnV15EmbeddingModel();

    float[] embedPassage(String title, String heading, String text) {
        return model.embed(title + "\n" + heading + "\n" + text).content().vector();
    }

    float[] embedQuery(String query) {
        return model.embed(QUERY_INSTRUCTION + query).content().vector();
    }

    /** pgvector's text form, {@code [0.1,0.2,...]}: the SQL casts it, so no pgvector JDBC type is needed. */
    static String literal(float[] vector) {
        StringBuilder s = new StringBuilder(vector.length * 12).append('[');
        for (int i = 0; i < vector.length; i++) {
            s.append(i == 0 ? "" : ",").append(vector[i]);
        }
        return s.append(']').toString();
    }
}
