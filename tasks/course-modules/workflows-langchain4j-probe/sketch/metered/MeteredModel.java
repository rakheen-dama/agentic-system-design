package com.agenticsystemdesign.workflows.metered;

import com.agenticsystemdesign.workflows.metered.ModelFailure.Kind;
import dev.langchain4j.exception.InternalServerException;
import dev.langchain4j.exception.RateLimitException;
import dev.langchain4j.model.chat.Capability;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ChatRequestParameters;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.TokenUsage;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The framework's client, with what it leaves open around a call. One per agent and run. */
public final class MeteredModel implements ChatModel {

    /** US dollars for a million tokens. A local model gets a shadow price. */
    public record Price(double input, double output) { }

    private static final Logger LOG = LoggerFactory.getLogger(MeteredModel.class);
    private static final int ATTEMPTS = 3;
    private static final int TEMPLATE_BYTES = 300; // what a chat template adds around our own words

    private final ChatModel client;
    private final Run run;
    private final Price price;
    private final Duration callLimit;
    private final String agent;
    private final ChatRequestParameters settings;

    public MeteredModel(ChatModel client, Run run, Price price, Duration callLimit) {
        this(client, run, price, callLimit, "unnamed", client.defaultRequestParameters());
    }

    private MeteredModel(ChatModel client, Run run, Price price, Duration callLimit, String agent,
                         ChatRequestParameters settings) {
        this.client = client;
        this.run = run;
        this.price = price;
        this.callLimit = callLimit;
        this.agent = agent;
        this.settings = settings;
    }

    /** The same run and client for one agent, with its name in the log and its own reply limit and temperature. */
    public MeteredModel as(String agent, int maxReplyTokens, Double temperature) {
        return new MeteredModel(client, run, price, callLimit, agent,
                settings.overrideWith(ChatRequestParameters.builder()
                        .maxOutputTokens(maxReplyTokens).temperature(temperature).build()));
    }

    @Override
    public ChatResponse doChat(ChatRequest request) {
        for (int attempt = 1; ; attempt++) {
            try {
                return attempt(request, attempt);
            } catch (ModelFailure failure) {
                if (attempt == ATTEMPTS || !failure.worthAnotherTry()) {
                    throw failure;
                }
            }
            pause(Duration.ofMillis(500L * attempt));
        }
    }

    private ChatResponse attempt(ChatRequest request, int attempt) {
        double worstUsd = worstCase(request);
        run.reserve(worstUsd); // refused: nothing is sent
        long start = System.nanoTime();
        double chargeUsd = worstUsd; // unless a reply says how many tokens it really took
        TokenUsage usage = null;
        String outcome = "OK";
        try {
            ChatResponse reply = send(request, shorter(callLimit, run.timeLeft()));
            usage = reply.tokenUsage();
            if (usage != null && usage.inputTokenCount() != null && usage.outputTokenCount() != null) {
                chargeUsd = cost(usage.inputTokenCount(), usage.outputTokenCount());
            }
            return reply;
        } catch (ModelFailure failure) {
            outcome = failure.getMessage();
            throw failure;
        } finally {
            settle(request, attempt, outcome, usage, worstUsd, chargeUsd, start);
        }
    }

    /** The client's own timeout ends when the headers arrive. This one covers the body too, and hangs up. */
    private ChatResponse send(ChatRequest request, Duration limit) {
        FutureTask<ChatResponse> call = new FutureTask<>(() -> client.chat(request));
        Thread.ofVirtual().start(call);
        try {
            return call.get(limit.toNanos(), TimeUnit.NANOSECONDS);
        } catch (ExecutionException e) {
            throw new ModelFailure(kindOf(e.getCause()), e.getCause().getClass().getSimpleName());
        } catch (TimeoutException e) {
            throw new ModelFailure(Kind.TIMED_OUT, "after " + limit.toMillis() + " ms");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ModelFailure(Kind.INTERRUPTED, "the caller left");
        } finally {
            call.cancel(true);
        }
    }

    private static Kind kindOf(Throwable cause) {
        return switch (cause) {
            case RateLimitException e -> Kind.RATE_LIMITED;
            case InternalServerException e -> Kind.SERVER_ERROR;
            case dev.langchain4j.exception.TimeoutException e -> Kind.TIMED_OUT;
            default -> Kind.FAILED;
        };
    }

    /** A token is nearly always at least one byte, so this is nearly always too high. */
    private double worstCase(ChatRequest request) {
        Integer maxReply = request.maxOutputTokens();
        if (maxReply == null || maxReply < 1) { // 0 and -1 mean "no limit" to some servers
            throw new IllegalArgumentException("a call needs a reply limit above 0");
        }
        String sent = request.messages() + "" + request.toolSpecifications() + request.responseFormat();
        return cost(TEMPLATE_BYTES + sent.getBytes(StandardCharsets.UTF_8).length, maxReply);
    }

    private double cost(long input, long output) {
        return (input * price.input() + output * price.output()) / 1_000_000;
    }

    private void settle(ChatRequest request, int attempt, String outcome, TokenUsage usage, double worstUsd,
                        double chargeUsd, long start) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("agent", agent);
        event.put("model", String.valueOf(request.modelName()));
        event.put("attempt", attempt);
        event.put("outcome", outcome);
        event.put("input", usage == null ? "not reported" : usage.inputTokenCount());
        event.put("output", usage == null ? "not reported" : usage.outputTokenCount());
        event.put("cached", "not reported"); // LangChain4j drops Ollama's count, so the cost is an upper bound
        event.put("costUsd", chargeUsd);
        event.put("ms", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
        run.settle(worstUsd, chargeUsd, event);
        LOG.info("run={} {}", run.id(), event);
    }

    private void pause(Duration backoff) {
        try {
            Thread.sleep(shorter(backoff, run.timeLeft()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ModelFailure(Kind.INTERRUPTED, "the caller left");
        }
    }

    private static Duration shorter(Duration a, Duration b) {
        return a.compareTo(b) < 0 ? a : b;
    }

    @Override
    public ChatRequestParameters defaultRequestParameters() {
        return settings;
    }

    @Override
    public Set<Capability> supportedCapabilities() {
        return client.supportedCapabilities();
    }
}
