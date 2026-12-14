package com.agenticsystemdesign.incidentinvestigationagent.gateway;

import com.agenticsystemdesign.incidentinvestigationagent.AgentProperties.Retry;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.BudgetLedger.Caller;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ModelRoutes.Route;
import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The only way this module talks to a model, for every role. Every call:
 * <ol>
 *   <li>picks the role's adapter from the investigation's profile ({@link ModelRoutes}), the one frozen in its
 *       version at intake, so a replay of another version runs on that version's models;</li>
 *   <li>checks that input plus reply room fits the window the harness budgets for that role
 *       ({@link ContextBudget}, from the profile);</li>
 *   <li>reserves the call's worst case on the investigation's budget row, which also counts the call (refused before
 *       sending if the row is closed, the money doesn't fit or the call count is used up);</li>
 *   <li>calls the adapter; on a retryable failure, backs off (exponential, jitter, at least Retry-After) and goes to
 *       3 for a new attempt;</li>
 *   <li>prices the usage, settles the reservation and writes one log line.</li>
 * </ol>
 * The log line has the role, author, model, tokens (cached and reasoning too), cost and latency; never the prompt.
 */
public class ModelGateway {

    private static final Logger CALLS = LoggerFactory.getLogger("llm.calls");

    private final ModelRoutes routes;
    private final BudgetLedger budgets;
    private final PriceTable prices;
    private final Retry retry;
    private final Function<String, String> profileOf;

    /** @param profileOf an investigation's profile (from its frozen version) */
    public ModelGateway(ModelRoutes routes, BudgetLedger budgets, PriceTable prices, Retry retry,
                        Function<String, String> profileOf) {
        this.routes = routes;
        this.budgets = budgets;
        this.prices = prices;
        this.retry = retry;
        this.profileOf = profileOf;
        // refuse to start with a model we can't price, in any runnable profile
        routes.runnable().values().forEach(roles -> roles.values().forEach(r -> prices.priceOf(r.adapter().model())));
    }

    public ModelResponse call(Role role, String investigationId, String author, ModelRequest request) {
        Route route = route(role, investigationId);
        ModelAdapter adapter = route.adapter();
        int contextWindow = route.budget().contextWindow();
        int estimatedInput = TokenEstimator.estimate(request, adapter.charsPerToken());
        if (estimatedInput + request.maxOutputTokens() > contextWindow) {
            throw new ContextOverflowException(role, estimatedInput, request.maxOutputTokens(), contextWindow);
        }
        double worstCase = prices.worstCase(adapter.model(), estimatedInput, request.maxOutputTokens());
        var caller = new Caller(investigationId, request.callKey(), role, author, adapter.provider(),
                adapter.model());
        var options = new CallOptions(role, author, request.think() != null ? request.think() : route.think(),
                route.effort(), contextWindow);

        for (int attempt = 1; ; attempt++) {
            long callId = budgets.reserve(caller, worstCase);
            long start = System.nanoTime();
            ModelResponse priced;
            try {
                ModelResponse response = adapter.complete(request, options);
                priced = response.withCost(prices.cost(adapter.model(), response.usage()));
            } catch (ModelException e) {
                // A call that may have been billed (it timed out after sending, the model wrote a garbled tool call)
                // is charged its worst case, so a retry can't spend the same allowance again.
                budgets.settle(callId, "FAILED", ModelResponse.Usage.NONE, e.maybeBilled() ? worstCase : 0,
                        elapsedMs(start));
                CALLS.warn("investigation={} role={} author={} model={} attempt={} failed status={} retryable={}: {}",
                        investigationId, role, author, adapter.model(), attempt, e.status(), e.retryable(),
                        e.getMessage());
                if (e.retryable() && attempt < retry.maxAttempts()) {
                    sleep(backoff(attempt, e.retryAfter()));
                    continue;
                }
                if (ModelException.isMalformedToolCall(e)) {
                    throw e; // the model's mistake: the harness tells the model and counts it toward the repair limit
                }
                throw new ModelUnavailableException("%s gave up after %d attempt(s): %s"
                        .formatted(adapter.provider(), attempt, e.getMessage()), e);
            } catch (RuntimeException e) {
                // Cancelled or interrupted mid-call (the hard limit): the request may have been sent, so it is
                // charged its reservation.
                budgets.settle(callId, "FAILED", ModelResponse.Usage.NONE, worstCase, elapsedMs(start));
                throw e;
            }
            budgets.settle(callId, "OK", priced.usage(), priced.costUsd(), priced.latencyMs());
            log(investigationId, role, author, priced, attempt, request);
            return priced;
        }
    }

    /** The same estimate the window check uses, for callers that budget their own context (compaction). */
    public int estimateInput(Role role, String investigationId, ModelRequest request) {
        return TokenEstimator.estimate(request, route(role, investigationId).adapter().charsPerToken());
    }

    /** The role's context budget on the investigation's profile: its compaction thresholds and reply room. */
    public ContextBudget budget(Role role, String investigationId) {
        return route(role, investigationId).budget();
    }

    private Route route(Role role, String investigationId) {
        return routes.of(profileOf.apply(investigationId), role);
    }

    /** The active profile's name, recorded in each investigation's version. */
    public String profile() {
        return routes.profile();
    }

    /**
     * Checks a profile before a run asks for it.
     *
     * @throws ModelUnavailableException if it isn't configured, or needs a credential that isn't set
     */
    public void requireProfile(String profile) {
        routes.require(profile);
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

    private static void log(String investigationId, Role role, String author, ModelResponse r, int attempt,
                            ModelRequest request) {
        var u = r.usage();
        CALLS.info("investigation={} role={} author={} model={} attempt={} tools={} in={} cached={} out={} "
                        + "reasoning={} toolCalls={} cost=${} latency={}ms finish={}",
                investigationId, role, author, r.model(), attempt, request.tools().size(), u.inputTokens(),
                u.cachedInputTokens(), u.outputTokens(), u.reasoningTokens(), r.toolCalls().size(),
                "%.6f".formatted(r.costUsd()), r.latencyMs(), r.finishReason());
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
