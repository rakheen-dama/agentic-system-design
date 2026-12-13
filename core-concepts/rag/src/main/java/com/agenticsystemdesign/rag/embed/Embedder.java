package com.agenticsystemdesign.rag.embed;

/**
 * Turns text into a vector that represents its meaning. Passages and queries are embedded differently: some
 * models (bge among them) want an instruction in front of a query.
 */
public interface Embedder {

    /** Stored with every cached vector: vectors from different models must never be compared. */
    String modelId();

    int dimensions();

    /** The most tokens the model reads; anything longer would be cut or averaged, so the chunker stays below. */
    int maxInputTokens();

    /** Size of a text in this model's own tokens (special tokens excluded). */
    int countTokens(String text);

    /** @throws IllegalArgumentException when the text is longer than {@link #maxInputTokens()} */
    float[] embedPassage(String text);

    float[] embedQuery(String query);
}
