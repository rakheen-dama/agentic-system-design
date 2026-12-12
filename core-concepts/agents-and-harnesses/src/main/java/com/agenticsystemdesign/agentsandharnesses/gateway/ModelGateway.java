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
 *   <li>reserve the call's worst-case cost in the task's durable ledger (refuse before sending);</li>
 *   <li>call the adapter; on a retryable failure, back off (exponential, jitter, at least Retry-After) and retry;</li>
 *   <li>price the usage, settle the reservation to the real cost, write one log line.</li>
 * </ol>
 * The log line has sizes, tokens, cost and latency, never the prompt: a prompt can hold private data.
 */
public class ModelGateway {

    private static final Logger CALLS = LoggerFactory.getLogger("llm.calls");

    private final ModelAdapter adapter;
    private final SpendLedger ledger;
    private final PriceTable prices;
    private final Retry retry;

    public ModelGateway(ModelAdapter adapter, SpendLedger ledger, PriceTable prices, Retry retry) {
        this.adapter = adapter;
        this.ledger = ledger;
        this.prices = prices;
        this.retry = retry;
    }

    public ModelResponse complete(ModelRequest request) {
        int estimatedInput = estimateTokens(request.messages(), request.tools());
        if (estimatedInput + request.maxOutputTokens() > adapter.contextWindow()) {
            throw new ContextOverflowException(request.purpose(), estimatedInput, request.maxOutputTokens(),
                    adapter.contextWindow());
        }
        double worstCase = prices.worstCase(adapter.model(), estimatedInput, request.maxOutputTokens());
        for (int attempt = 1; ; attempt++) {
            long reservation = ledger.reserve(request, worstCase);
            Instant started = Instant.now();
            ModelResponse response;
            try {
                response = adapter.complete(request);
            } catch (ModelException e) {
                // Refused with a status: nothing was generated. A network failure may have been billed: worst case.
                ledger.release(reservation, e.status() > 0 ? 0 : worstCase, e.getMessage());
                CALLS.warn("task={} purpose={} provider={} attempt={} failed status={} retryable={}: {}",
                        request.runId(), request.purpose(), adapter.provider(), attempt, e.status(), e.retryable(),
                        e.getMessage());
                if (!e.retryable() || attempt >= retry.maxAttempts()) {
                    throw new ModelUnavailableException("%s gave up after %d attempt(s): %s"
                            .formatted(adapter.provider(), attempt, e.getMessage()), e);
                }
                sleep(backoff(retry.baseDelay(), retry.maxDelay(), attempt, e.retryAfter()));
                continue;
            } catch (RuntimeException e) {
                ledger.release(reservation, worstCase, e.getMessage());
                throw e;
            }
            ModelResponse priced = response.withCost(prices.cost(response.model(), response.usage()));
            // If this fails, the reservation stays at the worst case: counted, never lost.
            ledger.settle(reservation, request, priced, started, estimatedInput);
            log(request, priced, attempt);
            return priced;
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
