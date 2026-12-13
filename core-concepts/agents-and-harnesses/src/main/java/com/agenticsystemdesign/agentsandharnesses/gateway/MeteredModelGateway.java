package com.agenticsystemdesign.agentsandharnesses.gateway;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelAdapter;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelCallException;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelReply;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelTurn;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolCall;
import com.agenticsystemdesign.agentsandharnesses.contracts.Trace;
import com.agenticsystemdesign.agentsandharnesses.contracts.Usage;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * The one way to a model, whichever provider is behind it: an attempt at a call for one run-record seq, priced
 * before it is sent, metered, logged, and held within the attempt's cost cap.
 *
 * <p>Guarantees:
 * <ul>
 *   <li>An attempt is priced before anything is sent ({@link #reserve}): tries = min(retry limit, what the cap
 *       covers at one try's worst case, estimated input + {@code maxOutputTokens}). It is never charged more than
 *       tries x worst case, so the caller can declare that reservation before the first try.</li>
 *   <li>A failed try is charged at its worst case: the gateway can't see the provider's bill, so it errs high.</li>
 *   <li>Only failures that cost nothing (429, 529/503, connection refused) are retried here. Anything that may have
 *       been billed ends the attempt; the workflow decides whether to make another, with what is left.</li>
 *   <li>Every try is in the call log ({@link CallLog}) before the gateway moves on, a cancelled one included.</li>
 *   <li>Every tool call has an id: a missing one becomes {@code call_<seq>_<index>}, so a retried turn gets the same
 *       ids (Ollama sends none).</li>
 * </ul>
 * The cap holds as long as the input estimate isn't low: {@link TokenEstimator} errs high, the reply can't pass
 * {@code maxOutputTokens}, and a low estimate is logged as a warning. If it is low, the overshoot is that one call's
 * input underestimate, and the next call's cap is what is left.
 */
@Component
public class MeteredModelGateway implements ModelGateway {

    private static final Logger log = LoggerFactory.getLogger("llm.calls");

    private final ModelAdapter adapter;
    private final PriceTable prices;
    private final TokenEstimator estimator;
    private final CallLog calls;
    private final AgentProperties.Retry retry;

    @Autowired
    public MeteredModelGateway(ObjectProvider<ModelAdapter> adapters, TokenEstimator estimator,
                               AgentProperties properties, Trace trace) {
        this(adapter(adapters, properties), new PriceTable(properties.pricing()), estimator, trace,
                properties.retry());
    }

    MeteredModelGateway(ModelAdapter adapter, PriceTable prices, TokenEstimator estimator, Trace trace,
                        AgentProperties.Retry retry) {
        this.adapter = adapter;
        this.prices = prices;
        this.estimator = estimator;
        this.calls = new CallLog(trace);
        this.retry = retry;
    }

    @Override
    public Attempt reserve(ModelRequest request, double maxCostUsd) {
        if (request.maxOutputTokens() <= 0) {
            // Ollama reads num_predict 0 as "unlimited" (llm-fundamentals): no budget could bound that reply.
            throw new ModelCallException(ModelCallException.Kind.BAD_REQUEST, "maxOutputTokens must be positive");
        }
        int raw = TokenEstimator.raw(request);
        int estimated = estimator.estimate(raw);
        double worstCase = prices.worstCase(adapter.model(), estimated, request.maxOutputTokens());
        int tries = BudgetMath.attemptsAllowed(maxCostUsd, worstCase, retry.maxAttempts());
        if (tries == 0) {
            throw exhausted(worstCase, maxCostUsd, maxCostUsd);
        }
        return new MeteredAttempt(request, raw, estimated, worstCase, tries, maxCostUsd);
    }

    /** One priced attempt: its tries, each charged before the gateway moves on. */
    private final class MeteredAttempt implements Attempt {

        private final ModelRequest request;
        private final int raw;
        private final int estimated;
        private final double worstCase;
        private final int tries;
        private final double cap;
        private double charged;

        private MeteredAttempt(ModelRequest request, int raw, int estimated, double worstCase, int tries,
                               double cap) {
            this.request = request;
            this.raw = raw;
            this.estimated = estimated;
            this.worstCase = worstCase;
            this.tries = tries;
            this.cap = cap;
        }

        @Override
        public double reservedUsd() {
            return tries * worstCase;
        }

        @Override
        public double chargedUsd() {
            return charged;
        }

        @Override
        public ModelTurn call(int seq, int attempt) {
            String model = adapter.model();
            for (int attemptTry = 1; ; attemptTry++) {
                long start = System.nanoTime();
                ModelReply reply;
                try {
                    reply = adapter.complete(request);
                } catch (RuntimeException failure) {
                    charged += worstCase;
                    long delay = inProcessDelay(failure, attemptTry);
                    boolean retryHere = delay >= 0 && attemptTry < tries;
                    calls.record(request.runId(), model, seq, attempt, attemptTry, tries,
                            retryHere ? CallLog.RETRIED : CallLog.FAILED,
                            new Usage(0, 0, 0, 0, estimated, millisSince(start)), worstCase, worstCase,
                            failure.getMessage());
                    if (!retryHere) {
                        if (delay >= 0 && tries < retry.maxAttempts()) {
                            throw exhausted(worstCase, cap - charged, cap); // money stopped it
                        }
                        throw failure;
                    }
                    pause(delay, failure);
                    continue;
                }
                // A reply: charged at its real cost. If its trace row can't be written, that failure ends the
                // attempt as it is (the charge stays the real cost, not a worst case on top of it).
                Usage reported = reply.usage() == null ? Usage.NONE : reply.usage();
                Usage usage = new Usage(reported.inputTokens(), reported.outputTokens(),
                        reported.cachedInputTokens(), reported.cacheWriteTokens(), estimated, millisSince(start));
                double cost = prices.cost(model, usage);
                charged += cost;
                calls.record(request.runId(), model, seq, attempt, attemptTry, tries, CallLog.OK, usage, cost,
                        worstCase, null);
                estimator.calibrate(raw, usage.inputTokens());
                if (cost > worstCase) {
                    log.warn("run={} seq={}: the input estimate was low ({} estimated, {} real): this call cost "
                            + "${} against a reservation of ${}", request.runId(), seq, estimated,
                            usage.inputTokens(), cost, worstCase);
                }
                return new ModelTurn(seq, withIds(reply.toolCalls(), seq), reply.text(), usage, charged, worstCase,
                        attempt);
            }
        }
    }

    /**
     * The adapter {@code agent.model.provider} selected. {@code scripted} has none in the app (the tests bring their
     * own), so starting the app with it fails here, saying so, rather than at the first model call.
     */
    private static ModelAdapter adapter(ObjectProvider<ModelAdapter> adapters, AgentProperties properties) {
        ModelAdapter adapter = adapters.getIfUnique();
        if (adapter == null) {
            throw new IllegalStateException("agent.model.provider=" + properties.model().provider() + " gives no "
                    + "model adapter: the scripted model exists only in the tests. Run the app with ollama (the "
                    + "default) or anthropic.");
        }
        return adapter;
    }

    /** How long to wait before retrying in-process, or -1 if this failure must not be retried here. */
    private long inProcessDelay(RuntimeException failure, int attemptTry) {
        if (!(failure instanceof ModelCallException call) || !call.costsNothing()
                || Thread.currentThread().isInterrupted()) {
            return -1;
        }
        long max = retry.maxDelay().toMillis();
        long delay = call.retryAfterMillis() > 0 ? call.retryAfterMillis()
                : BudgetMath.backoffMillis(attemptTry, retry.baseDelay().toMillis(), max);
        // A provider that asks for a longer pause than a worker should hold a call gets it from Temporal's retry.
        return delay <= max ? delay : -1;
    }

    private static void pause(long millis, RuntimeException failure) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); // the run was cancelled while waiting: stop, don't retry
            throw failure;
        }
    }

    private static List<ToolCall> withIds(List<ToolCall> toolCalls, int seq) {
        List<ToolCall> out = new ArrayList<>(toolCalls.size());
        for (int i = 0; i < toolCalls.size(); i++) {
            ToolCall call = toolCalls.get(i);
            boolean missing = call.id() == null || call.id().isBlank();
            out.add(missing ? new ToolCall("call_" + seq + "_" + (i + 1), call.name(), call.argumentsJson()) : call);
        }
        return out;
    }

    private static BudgetExhaustedException exhausted(double worstCase, double left, double cap) {
        return new BudgetExhaustedException(String.format(Locale.ROOT,
                "one try may cost $%.6f but $%.6f of this attempt's $%.6f is left", worstCase, Math.max(0, left),
                cap));
    }

    private static long millisSince(long startNanos) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
    }
}
