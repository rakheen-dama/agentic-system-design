package com.agenticsystemdesign.supportagent.gateway;

import com.agenticsystemdesign.supportagent.AgentProperties.Retry;
import com.agenticsystemdesign.supportagent.trace.TraceLog;
import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The only way this module talks to a model (agent, router, judge and compaction calls alike). Every call:
 * <ol>
 *   <li>checks that input plus reply room fits the window (the app enforces it: Ollama's MLX runner doesn't);</li>
 *   <li>reserves the call's worst case on its budget row (refused before sending if it doesn't fit);</li>
 *   <li>calls the adapter, streaming visible text to the sink;</li>
 *   <li>on a retryable failure, resets the sink, backs off (exponential, jitter, at least Retry-After) and goes to 2;</li>
 *   <li>prices the usage, settles the budget, writes one log line and one trace row.</li>
 * </ol>
 * The log line has sizes, tokens, cost and timings, never the prompt: it can hold customer data.
 */
public class ModelGateway {

    private static final Logger CALLS = LoggerFactory.getLogger("llm.calls");

    private final ModelAdapter adapter;
    private final BudgetLedger budgets;
    private final PriceTable prices;
    private final Retry retry;
    private final TraceLog trace;

    public ModelGateway(ModelAdapter adapter, BudgetLedger budgets, PriceTable prices, Retry retry, TraceLog trace) {
        this.adapter = adapter;
        this.budgets = budgets;
        this.prices = prices;
        this.retry = retry;
        this.trace = trace;
        prices.priceOf(adapter.model()); // refuse to start with a model we can't price
    }

    public ModelResponse complete(ModelRequest request) {
        return complete(request, DeltaSink.NONE);
    }

    public ModelResponse complete(ModelRequest request, DeltaSink sink) {
        int estimatedInput = estimateInput(request);
        if (estimatedInput + request.maxOutputTokens() > adapter.contextWindow()) {
            throw new ContextOverflowException(request.purpose(), estimatedInput, request.maxOutputTokens(),
                    adapter.contextWindow());
        }
        double worstCase = prices.worstCase(adapter.model(), estimatedInput, request.maxOutputTokens());
        // One reservation per call: a retried activity (a dead worker) reuses the reservation its first attempt made.
        String callKey = request.purpose() + "/" + request.caseId() + "/" + request.turn() + "/" + request.step();

        for (int attempt = 1; ; attempt++) {
            budgets.reserve(request.budgetKey(), callKey, worstCase);
            long start = System.nanoTime();
            ModelResponse priced;
            try {
                ModelResponse response = adapter.complete(request, sink);
                priced = response.withCost(prices.cost(adapter.model(), response.usage()));
                budgets.settle(request.budgetKey(), callKey, priced.costUsd());
            } catch (ModelException e) {
                // A call that may have been billed (it timed out after sending, the model wrote a garbled tool call)
                // is charged its worst case, so a retry can't spend the same allowance again.
                double charged = e.maybeBilled() ? worstCase : 0;
                budgets.settle(request.budgetKey(), callKey, charged);
                record(request, "failed", ModelResponse.Usage.NONE, charged, -1, elapsedMs(start));
                CALLS.warn("budget={} purpose={} provider={} attempt={} failed status={} retryable={}: {}",
                        request.budgetKey(), request.purpose(), adapter.provider(), attempt, e.status(),
                        e.retryable(), e.getMessage());
                if (e.retryable() && attempt < retry.maxAttempts()) {
                    sink.reset();
                    sleep(backoff(attempt, e.retryAfter()));
                    continue;
                }
                if (ModelException.isMalformedToolCall(e)) {
                    throw e; // the model's mistake: the harness tells the model and counts it toward the repair limit
                }
                throw new ModelUnavailableException("%s gave up after %d attempt(s): %s"
                        .formatted(adapter.provider(), attempt, e.getMessage()), e);
            } catch (RuntimeException e) {
                budgets.settle(request.budgetKey(), callKey, 0);
                throw e;
            }
            record(request, "ok", priced.usage(), priced.costUsd(), priced.timings().ttftMs(), elapsedMs(start));
            log(request, priced, attempt);
            return priced;
        }
    }

    public String provider() {
        return adapter.provider();
    }

    public String model() {
        return adapter.model();
    }

    public int contextWindow() {
        return adapter.contextWindow();
    }

    /** The same estimate the window check uses, for callers that budget their own context (the block window). */
    public int estimate(String text) {
        return TokenEstimator.estimate(text, adapter.charsPerToken());
    }

    public int estimateInput(ModelRequest request) {
        // as it will be sent: thinking that no longer fits is left out, so it takes no room
        return TokenEstimator.estimate(SignedThinking.of(request).messages(), adapter.charsPerToken())
                + TokenEstimator.estimateTools(request.tools(), adapter.charsPerToken());
    }

    private void record(ModelRequest r, String status, ModelResponse.Usage usage, double cost, long ttft, long ms) {
        trace.modelCall(new TraceLog.ModelCall(r.budgetKey(), r.caseId(), r.turn(), r.step(), r.purpose(), r.route(),
                adapter.provider(), adapter.model(), status, usage, cost, ttft, ms));
    }

    /** base x 2^(attempt-1), capped, plus up to half the base as jitter; never less than Retry-After. */
    private Duration backoff(int attempt, Duration retryAfter) {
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
        CALLS.info("budget={} case={} turn={} step={} purpose={} route={} model={} attempt={} tools={} in={} cached={} "
                        + "out={} reasoning={} toolCalls={} cost=${} ttft={}ms total={}ms finish={}",
                request.budgetKey(), request.caseId(), request.turn(), request.step(), request.purpose(),
                request.route(), r.model(), attempt, request.tools().size(), u.inputTokens(), u.cachedInputTokens(),
                u.outputTokens(), u.reasoningTokens(), r.toolCalls().size(), "%.6f".formatted(r.costUsd()),
                t.ttftMs(), t.totalMs(), r.finishReason());
    }

    private static long elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }

    private static void sleep(Duration wait) {
        try {
            Thread.sleep(wait);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ModelUnavailableException("interrupted while backing off", e);
        }
    }
}
