package com.agenticsystemdesign.rag.embed;

import ai.djl.huggingface.tokenizers.HuggingFaceTokenizer;
import dev.langchain4j.model.embedding.onnx.bgesmallenv15.BgeSmallEnV15EmbeddingModel;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * BAAI's bge-small-en-v1.5 (384 dimensions, MIT licence), run in the JVM by ONNX Runtime from the model shipped
 * inside langchain4j's jar: no download, no API key, and Ollama keeps its one model. Its vectors are unit length,
 * so cosine distance ranks them.
 *
 * <p>Two details of this model matter to the lesson:
 * <ul>
 *   <li>It reads at most 512 tokens, two of them special. langchain4j would split a longer text and average the
 *       pieces, which blurs the vector, so passages over the limit are refused and the chunker stays below it.</li>
 *   <li>Its authors recommend an instruction in front of short queries (not passages) for retrieval.</li>
 * </ul>
 * Tokens are counted with the model's own tokenizer file, the one the encoder uses.
 */
@Component
public class BgeSmallEmbedder implements Embedder {

    /** From the model card (huggingface.co/BAAI/bge-small-en-v1.5), for short query to passage retrieval. */
    static final String QUERY_INSTRUCTION = "Represent this sentence for searching relevant passages: ";
    private static final int MAX_TOKENS = 510; // 512 minus [CLS] and [SEP]

    private final BgeSmallEnV15EmbeddingModel model = new BgeSmallEnV15EmbeddingModel();
    private final HuggingFaceTokenizer tokenizer;

    public BgeSmallEmbedder() {
        try (InputStream json = BgeSmallEnV15EmbeddingModel.class.getResourceAsStream(
                "/bge-small-en-v1.5-tokenizer.json")) {
            if (json == null) {
                throw new IllegalStateException("bge-small-en-v1.5-tokenizer.json is missing from the model jar");
            }
            tokenizer = HuggingFaceTokenizer.newInstance(json,
                    Map.of("truncation", "false", "padding", "false", "addSpecialTokens", "false"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public String modelId() {
        return "bge-small-en-v1.5";
    }

    @Override
    public int dimensions() {
        return 384;
    }

    @Override
    public int maxInputTokens() {
        return MAX_TOKENS;
    }

    @Override
    public int countTokens(String text) {
        return tokenizer.encode(text, false, false).getIds().length;
    }

    @Override
    public float[] embedPassage(String text) {
        int tokens = countTokens(text);
        if (tokens > MAX_TOKENS) {
            throw new IllegalArgumentException("passage is " + tokens + " tokens; " + modelId() + " reads at most "
                    + MAX_TOKENS + " (the chunker must split it)");
        }
        return model.embed(text).content().vector();
    }

    @Override
    public float[] embedQuery(String query) {
        return model.embed(QUERY_INSTRUCTION + query).content().vector();
    }
}
