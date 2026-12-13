package com.agenticsystemdesign.agentsandharnesses.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.contracts.ChatMessage;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelAdapter;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelCallException;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelCallException.Kind;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelReply;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelTurn;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolCall;
import com.agenticsystemdesign.agentsandharnesses.contracts.Trace;
import com.agenticsystemdesign.agentsandharnesses.contracts.TraceEvent;
import com.agenticsystemdesign.agentsandharnesses.contracts.Usage;
import com.agenticsystemdesign.agentsandharnesses.gateway.ModelGateway.BudgetExhaustedException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/** Hardening, not the lesson: the gateway's retry and id rules against a fake provider and an in-memory call log. */
class MeteredModelGatewayHardeningTest {

    /** $1 per million tokens in and out: a worst case is easy to read. */
    private static final PriceTable PRICES = new PriceTable(Map.of("fake",
            new AgentProperties.Price(1.0, 1.0, 0.1, 1.0, "test")));
    private static final AgentProperties.Retry RETRY =
            new AgentProperties.Retry(3, Duration.ofMillis(1), Duration.ofMillis(200));

    private final Deque<Supplier<ModelReply>> replies = new ArrayDeque<>();
    private final List<TraceEvent> rows = new ArrayList<>();
    private int calls;

    private final ModelAdapter fake = new ModelAdapter() {
        public String provider() { return "fake"; }
        public String model() { return "fake"; }
        public int contextWindow() { return 8192; }
        public ModelReply complete(ModelRequest request) {
            calls++;
            return replies.removeFirst().get();
        }
    };

    private final Trace trace = new Trace() {
        public void record(TraceEvent event) { rows.add(event); }
        public List<TraceEvent> events(String runId) { return List.copyOf(rows); }
    };

    private final MeteredModelGateway gateway = new MeteredModelGateway(fake, PRICES, new TokenEstimator(), trace, RETRY);

    private static final ModelRequest REQUEST = new ModelRequest("run-1", false,
            List.of(ChatMessage.system("You fix bugs."), ChatMessage.user("Checkout total is negative.")),
            List.of(), 1000, 2);

    private static Supplier<ModelReply> fails(Kind kind, long retryAfterMillis) {
        return () -> { throw new ModelCallException(kind, "fake " + kind, retryAfterMillis, null); };
    }

    private static Supplier<ModelReply> replies(List<ToolCall> calls) {
        return () -> new ModelReply("", calls, new Usage(30, 10, 0, 0, 0, 0), "tool_use");
    }

    @Test
    void theMoneyLeftLimitsTheTriesAndAnExhaustedCapCallsNoModel() {
        double worstCase = PRICES.worstCase("fake", new TokenEstimator().estimate(TokenEstimator.raw(REQUEST)), 1000);
        replies.add(fails(Kind.OVERLOADED, 0));
        replies.add(fails(Kind.OVERLOADED, 0));
        replies.add(replies(List.of()));

        // Room for two worst cases: the retry limit (3) would allow a third try, the money doesn't. The attempt is
        // priced before anything is sent, and never charged past that reservation.
        ModelGateway.Attempt attempt = gateway.reserve(REQUEST, 2.5 * worstCase);
        assertThat(attempt.reservedUsd()).isCloseTo(2 * worstCase, within(1e-12));
        assertThat(calls).isZero();
        assertThatThrownBy(() -> attempt.call(7, 1)).isInstanceOf(BudgetExhaustedException.class);
        assertThat(calls).isEqualTo(2);
        assertThat(rows).extracting(TraceEvent::status).containsExactly(CallLog.RETRIED, CallLog.FAILED);
        assertThat(attempt.chargedUsd()).isCloseTo(2 * worstCase, within(1e-12));

        // The workflow's next attempt gets what is left: not one worst case, so no call is made.
        assertThatThrownBy(() -> gateway.reserve(REQUEST, 2.5 * worstCase - attempt.chargedUsd()))
                .isInstanceOf(BudgetExhaustedException.class);
        assertThat(calls).isEqualTo(2);
    }

    @Test
    void aRetryAfterIsHonouredButALongerOneIsLeftToTemporal() {
        replies.add(fails(Kind.RATE_LIMITED, 60));
        replies.add(replies(List.of()));
        long start = System.nanoTime();

        ModelTurn turn = gateway.reserve(REQUEST, 1.0).call(1, 1);

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThanOrEqualTo(Duration.ofMillis(60));
        assertThat(calls).isEqualTo(2);
        assertThat(turn.costUsd()).isGreaterThan(turn.worstCaseUsd()); // the 429 was charged at worst case

        replies.add(fails(Kind.RATE_LIMITED, 60_000)); // more than agent.retry.max-delay: don't hold the worker
        assertThatThrownBy(() -> gateway.reserve(REQUEST, 1.0).call(2, 1)).isInstanceOf(ModelCallException.class);
        assertThat(calls).isEqualTo(3);
    }

    @Test
    void missingToolCallIdsComeFromTheSeqSoARetriedTurnGetsTheSameIds() {
        List<ToolCall> noIds = List.of(new ToolCall(null, "read_file", "{\"path\":\"a\"}"),
                new ToolCall("toolu_9", "search_code", "{\"query\":\"b\"}"),
                new ToolCall("", "list_files", "{}"));
        replies.add(replies(noIds));

        ModelTurn turn = gateway.reserve(REQUEST, 1.0).call(12, 1);

        assertThat(turn.toolCalls()).extracting(ToolCall::id).containsExactly("call_12_1", "toolu_9", "call_12_3");
        assertThat(turn.usage().estimatedInputTokens()).isPositive();
        assertThat(turn.seq()).isEqualTo(12);
    }

    @Test
    void aCancelledTryIsStillLoggedAtItsWorstCase() throws Exception {
        var started = new java.util.concurrent.CountDownLatch(1);
        replies.add(() -> {
            started.countDown();
            try {
                Thread.sleep(Duration.ofMinutes(5));
                throw new AssertionError("never interrupted");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt(); // as an adapter does: the interrupt stays set
                throw new ModelCallException(Kind.SERVER_ERROR, "cancelled", 0, e);
            }
        });
        Trace interruptAware = new Trace() {
            public void record(TraceEvent event) {
                if (Thread.currentThread().isInterrupted()) {
                    throw new IllegalStateException("interrupted: the pool refuses the connection");
                }
                rows.add(event);
            }
            public List<TraceEvent> events(String runId) { return List.copyOf(rows); }
        };
        var gateway = new MeteredModelGateway(fake, PRICES, new TokenEstimator(), interruptAware, RETRY);
        ModelGateway.Attempt attempt = gateway.reserve(REQUEST, 1.0);
        var unexpected = new AtomicReference<Throwable>();
        var call = new Thread(() -> {
            try {
                attempt.call(3, 1);
            } catch (ModelCallException expected) {
                // the cancelled try
            } catch (Throwable t) {
                unexpected.set(t);
            }
        });
        call.start();
        try {
            assertThat(started.await(10, TimeUnit.SECONDS)).as("the call reached the provider (worker failure: %s)",
                    unexpected.get()).isTrue();
            call.interrupt();
            call.join(10_000);
            assertThat(call.isAlive()).as("the call stopped once interrupted").isFalse();
        } finally {
            call.interrupt();
            call.join(10_000);
        }

        assertThat(unexpected.get()).isNull();
        assertThat(rows).extracting(TraceEvent::status).containsExactly(CallLog.FAILED);
        assertThat(rows.getFirst().costUsd()).isEqualTo(attempt.chargedUsd()).isPositive();
    }

    @Test
    void aReplyWhoseTraceRowFailsIsChargedItsRealCostAndTheFailureEndsTheAttempt() {
        replies.add(replies(List.of()));
        Trace down = new Trace() {
            public void record(TraceEvent event) { throw new IllegalStateException("the trace database is down"); }
            public List<TraceEvent> events(String runId) { return List.of(); }
        };
        var gateway = new MeteredModelGateway(fake, PRICES, new TokenEstimator(), down, RETRY);
        ModelGateway.Attempt attempt = gateway.reserve(REQUEST, 1.0);

        assertThatThrownBy(() -> attempt.call(4, 1)).hasMessage("the trace database is down");
        assertThat(calls).isEqualTo(1);
        // The reply's own cost (30 in + 10 out at $1 per million), not a worst case on top of it.
        assertThat(attempt.chargedUsd()).isCloseTo(40e-6, within(1e-12));
    }

    @Test
    void anUnboundedReplyIsRefusedBeforeAnyCall() {
        var unbounded = new ModelRequest("run-1", false, REQUEST.messages(), List.of(), 0, 2);

        assertThatThrownBy(() -> gateway.reserve(unbounded, 1.0)).isInstanceOf(ModelCallException.class)
                .extracting(e -> ((ModelCallException) e).kind()).isEqualTo(Kind.BAD_REQUEST);
        assertThat(calls).isZero();
    }
}
