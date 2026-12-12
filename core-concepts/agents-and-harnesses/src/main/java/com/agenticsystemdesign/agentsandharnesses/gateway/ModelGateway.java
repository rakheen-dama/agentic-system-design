package com.agenticsystemdesign.agentsandharnesses.gateway;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties.Retry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The only way this module talks to a model. Every call takes the same path, whatever the provider:
 * <ol>
 *   <li>check that the input plus reply room fits the window;</li>
 *   <li>reserve the call's worst-case cost against the task's budget (refuse before sending);</li>
 *   <li>call the adapter; on a retryable failure, back off (exponential, jitter, at least Retry-After) and retry;</li>
 *   <li>price the usage, hand it to the observer (the trace), release the reservation, write one log line.</li>
 * </ol>
 * The log line has sizes, tokens, cost and latency, never the prompt: a prompt can hold private data.
 */
public class ModelGateway {

    private static final Logger CALLS = LoggerFactory.getLogger("llm.calls");

    private final ModelAdapter adapter;
    private final RunBudget budget;
    private final PriceTable prices;
    private final Retry retry;
    private final CallObserver observer;

    public ModelGateway(ModelAdapter adapter, RunBudget budget, PriceTable prices, Retry retry,
                        CallObserver observer) {
        this.adapter = adapter;
        this.budget = budget;
        this.prices = prices;
        this.retry = retry;
        this.observer = observer;
    }

    public ModelResponse complete(ModelRequest request) {
        int estimatedInput = estimateTokens(request.messages(), request.tools());
        if (estimatedInput + request.maxOutputTokens() > adapter.contextWindow()) {
            throw new ContextOverflowException(request.purpose(), estimatedInput, request.maxOutputTokens(),
                    adapter.contextWindow());
        }
        double worstCase = prices.worstCase(adapter.model(), estimatedInput, request.maxOutputTokens());
        for (int attempt = 1; ; attempt++) {
            budget.reserve(request.runId(), worstCase);
            Instant started = Instant.now();
            try {
                ModelResponse response = adapter.complete(request);
                ModelResponse priced = response.withCost(prices.cost(response.model(), response.usage()));
                observer.onCall(request, priced, started, estimatedInput); // recorded before the reservation goes
                log(request, priced, attempt);
                return priced;
            } catch (ModelException e) {
                CALLS.warn("task={} purpose={} provider={} attempt={} failed status={} retryable={}: {}",
                        request.runId(), request.purpose(), adapter.provider(), attempt, e.status(), e.retryable(),
                        e.getMessage());
                if (!e.retryable() || attempt >= retry.maxAttempts()) {
                    throw new ModelUnavailableException("%s gave up after %d attempt(s): %s"
                            .formatted(adapter.provider(), attempt, e.getMessage()), e);
                }
                sleep(backoff(retry.baseDelay(), retry.maxDelay(), attempt, e.retryAfter()));
            } finally {
                budget.release(request.runId(), worstCase);
            }
        }
    }

    /** base x 2^(attempt-1), capped, plus up to half the base as jitter; never less than Retry-After. */
    public static Duration backoff(Duration baseDelay, Duration maxDelay, int attempt, Duration retryAfter) {
        long base = baseDelay.toMillis();
        long exponential = Math.min(maxDelay.toMillis(), base << Math.min(20, attempt - 1));
        long jitter = base <= 1 ? 0 : ThreadLocalRandom.current().nextLong(base / 2 + 1);
        long wait = exponential + jitter;
        return Duration.ofMillis(retryAfter == null ? wait : Math.max(wait, retryAfter.toMillis()));
    }

    private static void sleep(Duration d) {
        try {
            Thread.sleep(d);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ModelUnavailableException("interrupted while backing off", e);
        }
    }

    private void log(ModelRequest request, ModelResponse r, int attempt) {
        var u = r.usage();
        CALLS.info("task={} agent={} purpose={} model={} attempt={} tools={} in={} cached={} out={} calls={} "
                        + "cost=${} total={}ms finish={}",
                request.runId(), request.scope().agent(), request.purpose(), r.model(), attempt,
                request.tools().size(), u.inputTokens(), u.cachedInputTokens(), u.outputTokens(),
                r.toolCalls().stream().map(ToolCall::name).toList(), "%.6f".formatted(r.costUsd()), r.totalMs(),
                r.finishReason());
    }

    public int estimateTokens(List<Message> messages, List<ToolDefinition> tools) {
        return TokenEstimator.estimate(messages, adapter.charsPerToken())
                + TokenEstimator.estimateTools(tools, adapter.charsPerToken());
    }

    public int contextWindow() {
        return adapter.contextWindow();
    }

    public String provider() {
        return adapter.provider();
    }

    public String model() {
        return adapter.model();
    }
}
