package com.agenticsystemdesign.llmfundamentals.conversation;

import com.agenticsystemdesign.llmfundamentals.conversation.ConversationStore.Conversation;
import com.agenticsystemdesign.llmfundamentals.conversation.ConversationStore.Turn;
import com.agenticsystemdesign.llmfundamentals.gateway.Message;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelGateway;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelRequest;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelRequest.Sampling;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelResponse;
import com.agenticsystemdesign.llmfundamentals.tokens.ContextBudget;
import com.agenticsystemdesign.llmfundamentals.tokens.TokenEstimator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Decides how much of a conversation goes into the next request.
 * <ul>
 *   <li><b>FULL</b> resends every turn. Each request grows with the conversation, so the total sent over a
 *       conversation grows with the square of its length, and eventually the window is full.</li>
 *   <li><b>WINDOW</b> sends the recent turns word for word, a running summary of the rest, and one older turn
 *       recalled when the new question shares enough words with it ("the exception you mentioned"). The full
 *       transcript stays in the store.</li>
 * </ul>
 * The summary is refreshed in batches: turns stay word for word until {@code recentTurns} more have aged out,
 * then one model call folds them into the summary. Refreshing on every request would put a model call on the
 * request path every time: fewer tokens in the prompt, but a slower answer (measured in the README).
 * Recall here is plain word overlap: small and visible. A system that needs better recall searches the
 * transcript by meaning (the RAG module).
 */
public class HistoryManager {

    public enum Mode { FULL, WINDOW }

    private static final Set<String> STOPWORDS = Set.of("about", "after", "again", "also", "because", "before",
            "could", "does", "from", "have", "just", "like", "make", "more", "only", "other", "please", "said",
            "should", "some", "than", "that", "their", "them", "then", "there", "these", "they", "this", "what",
            "when", "where", "which", "will", "with", "would", "your", "you're", "para", "como", "pero", "esto",
            "esta", "puedo", "tengo", "order", "orden", "pedido");

    private final ModelGateway gateway;
    private final int recentTurns;

    public HistoryManager(ModelGateway gateway, int recentTurns) {
        this.gateway = gateway;
        this.recentTurns = recentTurns;
    }

    public ConversationView view(Conversation c, Mode mode, String question, String runId) {
        List<Turn> turns = c.turns();
        if (mode == Mode.FULL) {
            return new ConversationView(null, null, turns, 0, List.of());
        }
        List<ModelResponse> summaryCalls = new ArrayList<>();
        int unsummarised = turns.size() - c.summarisedThrough();
        if (unsummarised > 2 * recentTurns) {
            // Fold the aged-out turns into the summary a chunk at a time, so each request fits the window.
            for (List<Turn> chunk : chunks(turns.subList(c.summarisedThrough(), turns.size() - recentTurns))) {
                ModelResponse r = summarise(c.summary(), chunk, runId);
                summaryCalls.add(r);
                c.summary(r.content().strip(), chunk.getLast().number());
            }
        }
        List<Turn> older = turns.subList(0, c.summarisedThrough());
        List<Turn> recent = turns.subList(c.summarisedThrough(), turns.size());
        Turn recalled = recall(question, older).orElse(null);
        return new ConversationView(c.summary(), recalled, recent, older.size(), summaryCalls);
    }

    /** Consecutive turns, grouped so each group's text takes at most half the context window. */
    private List<List<Turn>> chunks(List<Turn> turns) {
        int budget = gateway.contextWindow() / 2;
        List<List<Turn>> chunks = new ArrayList<>();
        List<Turn> current = new ArrayList<>();
        int tokens = 0;
        for (Turn t : turns) {
            int size = gateway.estimateTokens(t.content()) + TokenEstimator.TOKENS_PER_MESSAGE;
            if (!current.isEmpty() && tokens + size > budget) {
                chunks.add(current);
                current = new ArrayList<>();
                tokens = 0;
            }
            current.add(t);
            tokens += size;
        }
        if (!current.isEmpty()) {
            chunks.add(current);
        }
        return chunks;
    }

    private ModelResponse summarise(String previous, List<Turn> fresh, String runId) {
        StringBuilder sb = new StringBuilder("Current summary:\n")
                .append(previous == null ? "(none yet)" : previous).append("\n\nNew messages:\n");
        fresh.forEach(t -> sb.append("turn ").append(t.number()).append(" (")
                .append(t.role().name().toLowerCase(Locale.ROOT)).append("): ").append(t.content()).append('\n'));
        ModelRequest request = ModelRequest.of(runId, "summary", List.of(
                        Message.system("""
                                You keep a running summary of a customer-support conversation. Rewrite the current \
                                summary to include the new messages. Keep order ids, dates, amounts, decisions, and \
                                any promise or policy exception the assistant mentioned. At most 120 words. Plain \
                                text, no preamble."""),
                        Message.user(sb.toString())))
                .withMaxOutputTokens(300).withSampling(Sampling.greedy());
        ContextBudget.require(request, gateway);
        return gateway.complete(request);
    }

    /** The older turn sharing the most meaningful words with the question, if it shares at least two. */
    static Optional<Turn> recall(String question, List<Turn> older) {
        Set<String> wanted = words(question);
        return older.stream()
                .map(t -> new Scored(t, intersection(wanted, words(t.content()))))
                .filter(s -> s.score() >= 2)
                .max(Comparator.comparingInt(Scored::score).thenComparingInt(s -> s.turn().number()))
                .map(Scored::turn);
    }

    private record Scored(Turn turn, int score) { }

    private static int intersection(Set<String> a, Set<String> b) {
        return (int) a.stream().filter(b::contains).count();
    }

    /**
     * Lower-case words of four letters or more, stopwords dropped, a plural "s" folded ("items" = "item"), and
     * hyphens splitting words ("final-sale" = "final sale").
     */
    static Set<String> words(String text) {
        return Arrays.stream(text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+"))
                .filter(w -> w.length() >= 4 && !STOPWORDS.contains(w))
                .map(w -> w.length() > 4 && w.endsWith("s") && !w.endsWith("ss") ? w.substring(0, w.length() - 1) : w)
                .collect(Collectors.toSet());
    }
}
