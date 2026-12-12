package com.agenticsystemdesign.llmfundamentals.gateway;

import com.agenticsystemdesign.llmfundamentals.AgentProperties.Retry;
import com.agenticsystemdesign.llmfundamentals.budget.PriceTable;
import com.agenticsystemdesign.llmfundamentals.budget.RunBudget;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelAdapter.StreamListener;
import com.agenticsystemdesign.llmfundamentals.tokens.TokenEstimator;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The gateway's request path, the same for every provider:
 * <ol>
 *   <li>reserve a step and the call's worst-case cost against the run (refuse before sending);</li>
 *   <li>call the adapter;</li>
 *   <li>on a retryable failure, back off (exponential, with jitter, at least Retry-After) and go to 1, unless
 *       text had already streamed to the caller: then retrying would show it twice, and the provider may already
 *       have billed, so the call is charged its worst case and not retried;</li>
 *   <li>price the usage, add it to the run, and write one log line.</li>
 * </ol>
 * The log line has sizes, tokens, cost and timings, never the prompt or the answer: those can hold
 * customer data or secrets.
 */
public class DefaultModelGateway implements ModelGateway {

    private static final Logger CALLS = LoggerFactory.getLogger("llm.calls");

    private final ModelAdapter adapter;
    private final RunBudget budget;
    private final PriceTable prices;
    private final Retry retry;
    private final Sleeper sleeper;

    public DefaultModelGateway(ModelAdapter adapter, RunBudget budget, PriceTable prices, Retry retry,
                               Sleeper sleeper) {
        this.adapter = adapter;
        this.budget = budget;
        this.prices = prices;
        this.retry = retry;
        this.sleeper = sleeper;
    }

    @Override
    public ModelResponse complete(ModelRequest request, StreamListener listener) {
        int estimatedInput = estimateTokens(request.messages());
        double worstCase = prices.worstCase(adapter.model(), estimatedInput, request.maxOutputTokens());

        for (int attempt = 1; ; attempt++) {
            budget.reserve(request.runId(), worstCase);
            AtomicBoolean streamed = new AtomicBoolean();
            StreamListener tracking = (kind, text) -> {
                streamed.set(true);
                listener.onDelta(kind, text);
            };
            try {
                ModelResponse response = adapter.complete(request, tracking);
                ModelResponse priced = response.withCost(prices.cost(response.model(), response.usage()));
                budget.settle(request.runId(), worstCase, priced.usage(), priced.costUsd());
                log(request, priced, attempt);
                return priced;
            } catch (ModelException e) {
                budget.fail(request.runId(), worstCase, streamed.get() ? worstCase : 0);
                if (streamed.get()) {
                    throw new ModelUnavailableException("%s failed after streaming part of its reply; not retried, "
                            .formatted(adapter.provider()) + "charged its worst case: " + e.getMessage(), e);
                }
                CALLS.warn("run={} purpose={} provider={} attempt={} failed status={} retryable={}: {}",
                        request.runId(), request.purpose(), adapter.provider(), attempt, e.status(),
                        e.retryable(), e.getMessage());
                if (!e.retryable() || attempt >= retry.maxAttempts()) {
                    throw new ModelUnavailableException("%s gave up after %d attempt(s): %s"
                            .formatted(adapter.provider(), attempt, e.getMessage()), e);
                }
                sleeper.sleep(backoff(attempt, e.retryAfter()));
            } catch (RuntimeException e) {
                // e.g. the SSE client went away mid-stream: the provider may have billed for what was generated.
                budget.fail(request.runId(), worstCase, streamed.get() ? worstCase : 0);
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
        CALLS.info("run={} purpose={} model={} attempt={} in={} cached={} out={} reasoning={} cost=${} "
                        + "load={}ms prefill={}ms ttft={}ms decode={}ms total={}ms finish={}",
                request.runId(), request.purpose(), r.model(), attempt, u.inputTokens(), u.cachedInputTokens(),
                u.outputTokens(), u.reasoningTokens(), "%.6f".formatted(r.costUsd()), t.loadMs(), t.prefillMs(),
                t.firstContentMs(), t.decodeMs(), t.totalMs(), r.finishReason());
    }

    /**
     * Counting is a model call too (Ollama runs a one-token generation; Anthropic's endpoint is free): it takes a
     * step, is charged as input tokens (erring high for Anthropic), and gets a log line like any other call.
     */
    @Override
    public int countTokens(String runId, String text) {
        double worstCase = prices.worstCase(adapter.model(), estimateTokens(text), 1);
        budget.reserve(runId, worstCase);
        try {
            int tokens = adapter.countTokens(text);
            ModelResponse.Usage usage = new ModelResponse.Usage(tokens, 0, 0, 0, 0);
            double cost = prices.cost(adapter.model(), usage);
            budget.settle(runId, worstCase, usage, cost);
            CALLS.info("run={} purpose=count-tokens model={} in={} cost=${}", runId, adapter.model(), tokens,
                    "%.6f".formatted(cost));
            return tokens;
        } catch (RuntimeException e) {
            budget.fail(runId, worstCase, 0);
            throw e;
        }
    }

    @Override
    public int estimateTokens(List<Message> messages) {
        return TokenEstimator.estimate(messages, adapter.charsPerToken());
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
