package com.agenticsystemdesign.contextengineering.gateway;

import com.agenticsystemdesign.contextengineering.AgentProperties.Retry;
import com.agenticsystemdesign.contextengineering.budget.PriceTable;
import com.agenticsystemdesign.contextengineering.budget.RunBudget;
import com.agenticsystemdesign.contextengineering.tokens.ContextOverflowException;
import com.agenticsystemdesign.contextengineering.tokens.TokenEstimator;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The gateway's request path, the same for every provider and every kind of call:
 * <ol>
 *   <li>check that input plus reply room fits the window (the app enforces it: Ollama's MLX runner doesn't);</li>
 *   <li>reserve a step and the call's worst-case cost against the run (refuse before sending);</li>
 *   <li>call the adapter;</li>
 *   <li>on a retryable failure, back off (exponential, with jitter, at least Retry-After) and go to 1;</li>
 *   <li>price the usage, add it to the run, write one log line, and hand the exact request and response to the
 *       ledger.</li>
 * </ol>
 * The log line has sizes, tokens, cost and timings, never the prompt: it can hold customer data. The ledger keeps
 * the prompt in memory for the demo's "what did the model see?" endpoint.
 */
public class DefaultModelGateway implements ModelGateway {

    private static final Logger CALLS = LoggerFactory.getLogger("llm.calls");

    private final ModelAdapter adapter;
    private final RunBudget budget;
    private final PriceTable prices;
    private final Retry retry;
    private final Sleeper sleeper;
    private final CallObserver observer;

    public DefaultModelGateway(ModelAdapter adapter, RunBudget budget, PriceTable prices, Retry retry,
                               Sleeper sleeper, CallObserver observer) {
        this.adapter = adapter;
        this.budget = budget;
        this.prices = prices;
        this.retry = retry;
        this.sleeper = sleeper;
        this.observer = observer;
    }

    @Override
    public ModelResponse complete(ModelRequest request) {
        return call(request, () -> adapter.complete(request));
    }

    @Override
    public ModelResponse compact(ModelRequest request, String instructions) {
        return call(request, () -> adapter.compact(request, instructions));
    }

    private ModelResponse call(ModelRequest request, Supplier<ModelResponse> send) {
        int estimatedInput = estimateTokens(request.messages(), request.tools());
        if (estimatedInput + request.maxOutputTokens() > adapter.contextWindow()) {
            throw new ContextOverflowException(request.purpose(), estimatedInput, request.maxOutputTokens(),
                    adapter.contextWindow());
        }
        double worstCase = prices.worstCase(adapter.model(), estimatedInput, request.maxOutputTokens());

        for (int attempt = 1; ; attempt++) {
            budget.reserve(request.runId(), worstCase);
            try {
                ModelResponse response = send.get();
                ModelResponse priced = response.withCost(prices.cost(response.model(), response.usage()));
                budget.settle(request.runId(), worstCase, priced.usage(), priced.costUsd());
                log(request, priced, attempt);
                observer.onCall(request, priced);
                return priced;
            } catch (ModelException e) {
                // A call that may have been billed (it timed out after sending) is charged its worst case, so a
                // retry can't spend the same allowance again. One refused outright costs nothing.
                budget.fail(request.runId(), worstCase, e.maybeBilled() ? worstCase : 0);
                CALLS.warn("run={} purpose={} provider={} attempt={} failed status={} retryable={}: {}",
                        request.runId(), request.purpose(), adapter.provider(), attempt, e.status(),
                        e.retryable(), e.getMessage());
                if (!e.retryable() || attempt >= retry.maxAttempts()) {
                    throw new ModelUnavailableException("%s gave up after %d attempt(s): %s"
                            .formatted(adapter.provider(), attempt, e.getMessage()), e);
                }
                sleeper.sleep(backoff(attempt, e.retryAfter()));
            } catch (RuntimeException e) {
                budget.fail(request.runId(), worstCase, 0);
                throw e;
            }
        }
    }

    /** base x 2^(attempt-1), capped, plus up to half the base as jitter; never less than Retry-After. */
    Duration backoff(int attempt, Duration retryAfter) {
        long base = retry.baseDelay().toMillis();
        long exponential = Math.min(retry.maxDelay().toMillis(), base << (attempt - 1));
        long jitter = base <= 1 ? 0 : ThreadLocalRandom.current().nextLong(base / 2 + 1);
        long wait = exponential + jitter;
        if (retryAfter != null) {
            wait = Math.max(wait, retryAfter.toMillis());
        }
        return Duration.ofMillis(wait);
    }

    private void log(ModelRequest request, ModelResponse r, int attempt) {
        var u = r.usage();
        var t = r.timings();
        CALLS.info("run={} purpose={} model={} attempt={} tools={} in={} cached={} out={} reasoning={} "
                        + "toolCalls={} cost=${} prefill={}ms decode={}ms total={}ms finish={}",
                request.runId(), request.purpose(), r.model(), attempt, request.tools().size(), u.inputTokens(),
                u.cachedInputTokens(), u.outputTokens(), u.reasoningTokens(), r.toolCalls().size(),
                "%.6f".formatted(r.costUsd()), t.prefillMs(), t.decodeMs(), t.totalMs(), r.finishReason());
    }

    @Override
    public boolean supportsCompaction() {
        return adapter.supportsCompaction();
    }

    @Override
    public int estimateTokens(List<Message> messages, List<ToolDefinition> tools) {
        return TokenEstimator.estimate(messages, adapter.charsPerToken())
                + TokenEstimator.estimateTools(tools, adapter.charsPerToken());
    }

    @Override
    public int estimateTokens(String text) {
        return TokenEstimator.estimate(text, adapter.charsPerToken());
    }

    @Override
    public int contextWindow() {
        return adapter.contextWindow();
    }

    @Override
    public String provider() {
        return adapter.provider();
    }

    @Override
    public String model() {
        return adapter.model();
    }

    /** Waits between retries; tests pass one that records the delay instead of sleeping. */
    @FunctionalInterface
    public interface Sleeper {

        Sleeper REAL = d -> {
            try {
                Thread.sleep(d);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new ModelUnavailableException("interrupted while backing off", e);
            }
        };

        void sleep(Duration duration);
    }
}
