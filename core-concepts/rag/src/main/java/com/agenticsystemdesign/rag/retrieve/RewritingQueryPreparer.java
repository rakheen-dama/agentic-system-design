package com.agenticsystemdesign.rag.retrieve;

import com.agenticsystemdesign.rag.embed.Embedder;
import com.agenticsystemdesign.rag.gateway.Message;
import com.agenticsystemdesign.rag.gateway.ModelGateway;
import com.agenticsystemdesign.rag.gateway.ModelRequest;
import com.agenticsystemdesign.rag.gateway.ModelUnavailableException;
import com.agenticsystemdesign.rag.tokens.ContextOverflowException;
import com.agenticsystemdesign.rag.trace.Stages;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Component 7. "And how do I undo it?" finds nothing on its own: "it" lives in the conversation. So a follow-up
 * is rewritten into one standalone search question by one small model call (thinking off, temperature 0, a
 * JSON schema, ~80 tokens out), and that rewrite is what both searches use. Only the search changes: the
 * question the answer must address stays the user's own words.
 *
 * <p>The rewrite is checked before it is used (non-blank, at most {@value #MAX_CHARS} characters). A malformed
 * reply, an unavailable model or a conversation too long for the window falls back to "last user turn +
 * question", which keeps the referent in the search without the model; the stage detail says so. A first
 * question (no history) costs no call at all.
 *
 * <p>Then the search text is embedded as a query, through {@link QueryVectorCache}.
 */
@Component
public class RewritingQueryPreparer implements QueryPreparer {

    static final int MAX_CHARS = 300;
    /** Only the recent turns: a follow-up refers to what was just said, and the call stays small. */
    static final int RECENT_TURNS = 6;
    static final int MAX_TURN_CHARS = 1_000;

    private static final String INSTRUCTIONS = """
            You rewrite the user's follow-up question into one standalone search question for an internal \
            engineering wiki. Replace every reference to the conversation ("it", "that service", "the second \
            step") with what it refers to. Keep error codes, commands and names exactly as written. Do not \
            answer the question. Reply with JSON: {"query": "..."}.""";

    private final ModelGateway gateway;
    private final Embedder embedder;
    private final QueryVectorCache vectors;
    private final JsonMapper json;
    private final JsonNode schema;

    public RewritingQueryPreparer(ModelGateway gateway, Embedder embedder, QueryVectorCache vectors,
                                  JsonMapper json) {
        this.gateway = gateway;
        this.embedder = embedder;
        this.vectors = vectors;
        this.json = json;
        this.schema = json.readTree("""
                {"type":"object","properties":{"query":{"type":"string"}},"required":["query"]}""");
    }

    @Override
    public PreparedQuery prepare(String runId, String question, List<Turn> history, SearchOptions options,
                                 Stages stages) {
        if (question == null || question.isBlank()) {
            throw new IllegalArgumentException("question is required");
        }
        String searchText = question;
        if (options.rewrite() && !history.isEmpty()) {
            Rewrite rewrite = stages.time("rewrite", () -> rewrite(runId, question, history));
            searchText = rewrite.searchText();
            stages.note("rewrite", "searchText", searchText);
            rewrite.fallback().ifPresent(reason -> stages.note("rewrite", "fallback", reason));
        }
        float[] vector = options.vector() ? embed(searchText, stages) : null;
        return new PreparedQuery(question, searchText, !searchText.equals(question), vector);
    }

    private Rewrite rewrite(String runId, String question, List<Turn> history) {
        List<Turn> recent = history.subList(Math.max(0, history.size() - RECENT_TURNS), history.size());
        String conversation = recent.stream()
                .map(t -> (t.role() == Turn.Role.USER ? "User: " : "Assistant: ") + clip(t.text()))
                .collect(Collectors.joining("\n"));
        ModelRequest request = ModelRequest.of(runId, "rewrite", List.of(
                        Message.system(INSTRUCTIONS),
                        Message.user("Conversation so far:\n" + conversation + "\n\nFollow-up: " + question)
                                .withSection("history")))
                .withThink(false).withTemperature(0.0).withMaxOutputTokens(80).withSchema(schema);
        try {
            String reply = gateway.complete(request).content();
            return valid(reply).map(q -> new Rewrite(q, Optional.<String>empty()))
                    .orElseGet(() -> fallback(question, history, "malformed rewrite: " + clip(reply)));
        } catch (ModelUnavailableException | ContextOverflowException e) {
            return fallback(question, history, e.getMessage());
        }
    }

    /** The rewrite, if the reply is JSON with a usable {@code query}. */
    Optional<String> valid(String reply) {
        try {
            String query = json.readTree(reply).path("query").asString("").strip().replaceAll("\\s+", " ");
            return query.isEmpty() || query.length() > MAX_CHARS ? Optional.empty() : Optional.of(query);
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    private static Rewrite fallback(String question, List<Turn> history, String reason) {
        String lastUser = history.reversed().stream().filter(t -> t.role() == Turn.Role.USER)
                .map(Turn::text).findFirst().orElse("");
        return new Rewrite((clip(lastUser) + " " + question).strip(), Optional.of(reason));
    }

    private float[] embed(String searchText, Stages stages) {
        long start = System.nanoTime();
        Optional<float[]> cached = vectors.get(embedder.modelId(), searchText);
        float[] vector = cached.orElseGet(() -> {
            float[] v = embedder.embedQuery(searchText);
            vectors.put(embedder.modelId(), searchText, v);
            return v;
        });
        stages.record("embed", (System.nanoTime() - start) / 1_000_000, Map.of("cached", cached.isPresent()));
        return vector;
    }

    private static String clip(String text) {
        return text.length() <= MAX_TURN_CHARS ? text : text.substring(0, MAX_TURN_CHARS) + "...";
    }

    private record Rewrite(String searchText, Optional<String> fallback) { }
}
