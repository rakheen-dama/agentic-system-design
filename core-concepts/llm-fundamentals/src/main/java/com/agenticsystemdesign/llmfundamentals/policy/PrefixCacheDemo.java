package com.agenticsystemdesign.llmfundamentals.policy;

import com.agenticsystemdesign.llmfundamentals.gateway.Message;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelGateway;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelRequest;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelRequest.Sampling;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelResponse;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Prompt caching, measured. Several questions over the same long prefix (instructions plus the whole handbook),
 * then a follow-up appended to the conversation. A provider can reuse the work it did for a prefix it has seen,
 * and prefill only what's new. A timestamp at the top ({@code bust}) makes every prefix new.
 *
 * <p>Providers differ in <i>when</i> a shared prefix pays off. Anthropic caches up to a {@code cache_control}
 * breakpoint, so the second question already reads the handbook from cache. Ollama's MLX runner (0.40) restores
 * cached state from snapshots, and saves a snapshot where requests branch only once a request has branched there
 * ({@code mlxrunner/prefix_cache.go}): the first new question after a prefix misses, the ones after it hit, and
 * a turn appended to a conversation hits straight away. The questions here differ from their first word, so
 * they all branch at the same point.
 */
public class PrefixCacheDemo {

    private static final List<String> QUESTIONS = List.of(
            "Express shipping: how long does it take to arrive?",
            "Loyalty points: how long are they valid?",
            "Gift cards: how long are they valid?");
    private static final String FOLLOW_UP = "And can points be exchanged for cash?";

    private final ModelGateway gateway;
    private final PolicyStore store;

    public PrefixCacheDemo(ModelGateway gateway, PolicyStore store) {
        this.gateway = gateway;
        this.store = store;
    }

    /** One call: how much of the prompt came from the cache, and how long reading the rest took. */
    public record Call(String kind, String question, int inputTokens, int cachedInputTokens, long prefillMs,
                       long firstAnswerTokenMs, double costUsd, String answer) { }

    public List<Call> run(String runId, boolean bust) {
        List<Call> calls = new ArrayList<>();
        ModelResponse previous = null;
        for (String q : QUESTIONS) {
            previous = ask(runId, List.of(Message.system(prefix(bust)), Message.user(q)));
            calls.add(call("same prefix, new question", q, previous));
        }
        // The last exchange continues: the history is sent back unchanged, with one new turn on the end.
        ModelResponse followUp = ask(runId, List.of(Message.system(prefix(bust)), Message.user(QUESTIONS.getLast()),
                Message.assistant(previous.content()), Message.user(FOLLOW_UP)));
        calls.add(call("conversation, turn appended", FOLLOW_UP, followUp));
        return calls;
    }

    private String prefix(boolean bust) {
        return (bust ? "Request time: " + Instant.now() + "\n\n" : "")
                + "Answer the customer's question from the handbook in one sentence.\n\n" + store.handbook();
    }

    private ModelResponse ask(String runId, List<Message> messages) {
        return gateway.complete(ModelRequest.of(runId, "prefix-cache", messages)
                .withMaxOutputTokens(60).withSampling(Sampling.greedy()));
    }

    private static Call call(String kind, String question, ModelResponse r) {
        return new Call(kind, question, r.usage().inputTokens(), r.usage().cachedInputTokens(), r.timings().prefillMs(),
                r.timings().firstContentMs(), r.costUsd(), r.content());
    }
}
