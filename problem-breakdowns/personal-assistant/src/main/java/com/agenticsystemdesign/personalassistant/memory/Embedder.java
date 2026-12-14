package com.agenticsystemdesign.personalassistant.memory;

import dev.langchain4j.model.embedding.onnx.bgesmallenv15.BgeSmallEnV15EmbeddingModel;
import org.springframework.stereotype.Component;

/**
 * BAAI's bge-small-en-v1.5 (384 dimensions), run in the JVM by ONNX Runtime from the model inside langchain4j's jar:
 * no download, no API key, and Ollama keeps its one model loaded. Built in more depth in core-concepts/rag.
 *
 * <p>Notes, tombstones and forget requests are embedded as passages (so they compare with one another); a search
 * query gets the model's query instruction in front, as its authors recommend for short-query retrieval.
 */
@Component
class Embedder {

    /** From the model card (huggingface.co/BAAI/bge-small-en-v1.5). */
    static final String QUERY_INSTRUCTION = "Represent this sentence for searching relevant passages: ";

    private final BgeSmallEnV15EmbeddingModel model = new BgeSmallEnV15EmbeddingModel();

    float[] passage(String text) {
        return model.embed(text).content().vector();
    }

    float[] note(String title, String body) {
        return passage(title + "\n" + body);
    }

    float[] query(String query) {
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

    static float[] parse(String literal) {
        if (literal == null) {
            return null;
        }
        String[] parts = literal.substring(1, literal.length() - 1).split(",");
        float[] vector = new float[parts.length];
        for (int i = 0; i < parts.length; i++) {
            vector[i] = Float.parseFloat(parts[i]);
        }
        return vector;
    }
}
