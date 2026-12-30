package com.agenticsystemdesign.workflows.metered;

import com.agenticsystemdesign.workflows.metered.AgentProperties.Price;
import com.agenticsystemdesign.workflows.metered.ModelFailure.Kind;
import dev.langchain4j.exception.InternalServerException;
import dev.langchain4j.exception.RateLimitException;
import dev.langchain4j.model.chat.Capability;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ChatRequestParameters;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.FinishReason;
import dev.langchain4j.model.output.TokenUsage;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;

/** The framework's client, with what it leaves open: budget, deadline, cost. One per agent and run. */
public final class MeteredModel implements ChatModel {

    private static final Logger LOG = LoggerFactory.getLogger(MeteredModel.class);
    private static final int ATTEMPTS = 3;
    private static final int TEMPLATE_BYTES = 300; // what a chat template adds around our own words
    private static final String OK = "OK";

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

    /**
     * The same run and client for one agent, with its name in the log and its own limit and temperature.
     *
     * @param temperature null for the provider's own
     */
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
        TokenUsage usage = null;
        String outcome = OK;
        try {
            ChatResponse reply = send(request, shorter(callLimit, run.timeLeft()));
            usage = reply.tokenUsage();
            if (reply.aiMessage().hasToolExecutionRequests() && request.toolSpecifications().isEmpty()) {
                throw new ModelFailure(Kind.FAILED, "a tool call without tools"); // else it looks like a bug
            }
            if (reply.finishReason() == FinishReason.LENGTH) {
                outcome = OK + ", but cut off at our limit"; // what follows from it is no slip of the model
            }
            return reply;
        } catch (ModelFailure failure) {
            outcome = failure.getMessage();
            throw failure;
        } finally {
            settle(request, attempt, outcome, usage, worstUsd, start);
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

    /** Charged as reported; at the worst case if the call failed or nothing was reported. */
    private void settle(ChatRequest request, int attempt, String outcome, TokenUsage usage, double worstUsd,
                        long start) {
        Integer input = usage == null ? null : usage.inputTokenCount();
        Integer output = usage == null ? null : usage.outputTokenCount();
        double costUsd = input == null || output == null ? worstUsd : cost(input, output);
        Run.Call call = new Run.Call(Instant.now(), agent, request.modelName(), attempt, outcome, input,
                output, costUsd, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
        run.settle(worstUsd, call);
        // LangChain4j drops Ollama's count of cached tokens, so the cost is an upper bound.
        LOG.atLevel(outcome.startsWith(OK) ? Level.INFO : Level.ERROR)
                .log("{} {}, cached tokens: not reported", run.id(), call);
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

    /** LangChain4j merges these into every request: that is how {@link #as} reaches a call. */
    @Override
    public ChatRequestParameters defaultRequestParameters() {
        return settings;
    }

    @Override
    public Set<Capability> supportedCapabilities() {
        return client.supportedCapabilities();
    }
}
