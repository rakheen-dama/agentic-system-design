package com.agenticsystemdesign.deepresearchagent.gateway;

import com.agenticsystemdesign.deepresearchagent.run.LimitException;
import com.agenticsystemdesign.deepresearchagent.run.Run;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The only way to a model. Every call takes the same path, whatever the provider:
 * <ol>
 *   <li>admit it: its estimated size must fit the context window, its estimated worst case the run's budget, and the run
 *       must have a step left (see {@link Run} for what that guarantees);</li>
 *   <li>send it, and settle its reservation however it ends;</li>
 *   <li>after an outage, wait and start again at 1: a retry is a call like any other.</li>
 * </ol>
 * Each attempt, sent or refused, leaves one trace event and one log line: sizes, cost and times, never the prompt.
 */
public class ModelGateway {

    private static final Logger CALLS = LoggerFactory.getLogger("llm.calls");

    private final ModelAdapter adapter;
    private final Price price;
    private final int contextWindow;
    private final Retry retry;

    public ModelGateway(ModelAdapter adapter, Price price, int contextWindow, Retry retry) {
        if (contextWindow <= 0) {
            throw new IllegalArgumentException("contextWindow must be above 0, not " + contextWindow);
        }
        this.adapter = adapter;
        this.price = price;
        this.contextWindow = contextWindow;
        this.retry = retry;
    }

    /**
     * @throws LimitException when the call was refused, and so never sent
     * @throws ModelException when it was sent and failed; after an outage, when no retry is left or the run can't
     *                        afford one (the refusal is then its suppressed exception)
     */
    public ModelResponse complete(Run run, ModelRequest request) {
        int inputTokens = adapter.estimateInput(request);
        double worstCaseUsd = price.worstCase(inputTokens, adapter.mostOutput(request));
        ModelException outage = null;
        for (int attempt = 1; ; attempt++) {
            try {
                admit(run, request, attempt, inputTokens, worstCaseUsd);
                return send(run, request, attempt, worstCaseUsd);
            } catch (LimitException refused) {
                if (outage == null) {
                    throw refused;
                }
                outage.addSuppressed(refused); // the outage is why there is no answer, not the limit
                throw outage;
            } catch (ModelException e) {
                if (e.kind() != ModelException.Kind.RETRYABLE || attempt >= retry.maxAttempts()) {
                    throw e;
                }
                backOff(attempt, e);
                outage = e;
            }
        }
    }

    private void admit(Run run, ModelRequest request, int attempt, int inputTokens, double worstCaseUsd) {
        try {
            // Ours to check: Ollama's MLX runner ignores num_ctx and would simply run an oversized call. Room for thinking
            // isn't in it: only what an agent thought in earlier turns is, because it reads that again.
            if (request.maxOutputTokens() > contextWindow - inputTokens) {
                throw new LimitException(LimitException.Limit.CONTEXT,
                        "about %d input tokens plus %d for the reply don't fit the window of %d"
                                .formatted(inputTokens, request.maxOutputTokens(), contextWindow));
            }
            run.reserve(worstCaseUsd);
        } catch (LimitException e) {
            record(run, request, attempt, "REFUSED", Map.of("limit", e.limit().name()));
            throw e;
        }
    }

    private ModelResponse send(Run run, ModelRequest request, int attempt, double worstCaseUsd) {
        long start = System.nanoTime();
        double chargeUsd = worstCaseUsd; // unless the provider reports less: a call lost in flight is never free
        String outcome = "ERROR";        // unless it ends in one of the ways below: a bug in an adapter
        Map<String, Object> details = new LinkedHashMap<>();
        try {
            ModelResponse reply = adapter.complete(request);
            if (reply.usage().inputTokens() > 0) { // a reply without token counts isn't free either
                chargeUsd = price.cost(reply.usage());
            }
            reply = reply.measured(millisSince(start), chargeUsd);
            outcome = "OK";
            describe(reply, details);
            return reply;
        } catch (ModelException e) {
            outcome = e.kind().name();
            details.put("error", e.getMessage());
            throw e;
        } finally {
            run.settle(worstCaseUsd, chargeUsd);
            details.put("costUsd", chargeUsd);
            details.putIfAbsent("latencyMs", millisSince(start));
            record(run, request, attempt, outcome, details);
        }
    }

    private void backOff(int attempt, ModelException failure) {
        try {
            Thread.sleep(retry.delayAfter(attempt));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ModelException(ModelException.Kind.CANCELLED, "interrupted while waiting to retry", failure);
        }
    }

    private static void describe(ModelResponse reply, Map<String, Object> details) {
        details.put("inputTokens", reply.usage().inputTokens());
        details.put("cachedInputTokens", reply.usage().cachedInputTokens());
        details.put("outputTokens", reply.usage().outputTokens());
        if (reply.usage().thinkingTokens() > 0) {
            details.put("thinkingTokens", reply.usage().thinkingTokens()); // some of the output tokens
        }
        details.put("latencyMs", reply.latencyMs());
        details.put("modelMs", reply.modelMs());
        details.put("finishReason", reply.finishReason().name());
    }

    private void record(Run run, ModelRequest request, int attempt, String outcome, Map<String, Object> details) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("purpose", request.purpose());
        event.put("model", adapter.model());
        event.put("attempt", attempt);
        event.put("outcome", outcome);
        event.put("dollars", adapter.dollars());
        event.putAll(details);
        run.record("MODEL_CALL", event);
        CALLS.info("run={} {}", run.id(), event.entrySet().stream()
                .map(e -> e.getKey() + "=" + (e.getValue() instanceof Double usd
                        ? String.format(Locale.ROOT, "%.6f", usd) : e.getValue()))
                .collect(Collectors.joining(" ")));
    }

    private static long millisSince(long startNanos) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
    }
}
