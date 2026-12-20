package com.agenticsystemdesign.parallelization.fanout;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.agenticsystemdesign.parallelization.fanout.BranchResult.Failure;
import com.agenticsystemdesign.parallelization.fanout.BranchResult.FailureKind;
import com.agenticsystemdesign.parallelization.gateway.Message;
import com.agenticsystemdesign.parallelization.gateway.ModelException;
import com.agenticsystemdesign.parallelization.gateway.ModelException.Kind;
import com.agenticsystemdesign.parallelization.gateway.ModelRequest;
import com.agenticsystemdesign.parallelization.gateway.ModelResponse;
import com.agenticsystemdesign.parallelization.gateway.OllamaModel;
import com.agenticsystemdesign.parallelization.review.ReviewAggregator;
import com.agenticsystemdesign.parallelization.run.LimitException;
import com.agenticsystemdesign.parallelization.run.LimitException.Limit;
import com.agenticsystemdesign.parallelization.vote.Voter;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

@Timeout(20)
class FanOutHardeningTest {

    private final FanOut fanOut = new FanOut(BranchFailures::classify);

    @Test
    void interruptingTheCallerStopsEveryBranch() throws Exception {
        AtomicInteger inFlight = new AtomicInteger();
        CountDownLatch allThreeWork = new CountDownLatch(3);
        Callable<Void> hang = () -> {
            inFlight.incrementAndGet();
            allThreeWork.countDown();
            try {
                new CountDownLatch(1).await();
                return null;
            } finally {
                takeAMoment(); // run() has to wait for it
                inFlight.decrementAndGet();
            }
        };
        List<Branch<Void>> branches =
                List.of(new Branch<>("a", hang), new Branch<>("b", hang), new Branch<>("c", hang));
        AtomicInteger stillInFlight = new AtomicInteger(-1);
        AtomicBoolean stillInterrupted = new AtomicBoolean();
        AtomicBoolean cancelled = new AtomicBoolean();
        Thread caller = Thread.ofVirtual().start(() -> {
            Throwable thrown = catchThrowable(() ->
                    fanOut.run(branches, new Limits(3, Duration.ofMinutes(1), Duration.ofMinutes(1))));
            stillInFlight.set(inFlight.get());
            stillInterrupted.set(Thread.currentThread().isInterrupted());
            cancelled.set(thrown instanceof CancellationException);
        });

        allThreeWork.await();
        caller.interrupt();
        caller.join();

        assertThat(cancelled).isTrue();
        assertThat(stillInFlight).as("branches still working when run() threw").hasValue(0);
        assertThat(stillInterrupted).as("the caller can still see the interrupt").isTrue();
    }

    /** A cancelled call still holds its connection for a moment, so it still counts against the limit. */
    @Test
    void aSlotIsFreeOnlyWhenItsCallHasReallyEnded() {
        AtomicInteger inFlight = new AtomicInteger();
        AtomicInteger peak = new AtomicInteger();
        Callable<Void> hang = () -> {
            peak.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
            try {
                new CountDownLatch(1).await();
                return null;
            } finally {
                takeAMoment();
                inFlight.decrementAndGet();
            }
        };

        List<BranchResult<Void>> results = fanOut.run(List.of(new Branch<>("a", hang), new Branch<>("b", hang)),
                new Limits(1, Duration.ofMillis(50), Duration.ofSeconds(10)));

        assertThat(results).allSatisfy(result -> assertThat(result)
                .isInstanceOfSatisfying(BranchResult.TimedOut.class, late -> assertThat(late.started()).isTrue()));
        assertThat(peak).as("calls that held the one slot").hasValueLessThan(2);
    }

    @Test
    void waitingForASlotDoesNotUseUpABranchsOwnTime() {
        Callable<Void> hang = () -> {
            new CountDownLatch(1).await();
            return null;
        };
        assertThat(fanOut.run(List.of(new Branch<>("a", hang), new Branch<>("b", hang)),
                new Limits(1, Duration.ofMillis(300), Duration.ofSeconds(10)))).allSatisfy(result ->
                assertThat(result.elapsed()).isGreaterThanOrEqualTo(Duration.ofMillis(290)));
    }

    /** Hanging up takes a moment, and nothing cuts it short. */
    private static void takeAMoment() {
        long end = System.nanoTime() + 100_000_000;
        while (System.nanoTime() < end) {
            Thread.onSpinWait();
        }
    }

    @Test
    void aBranchThatBreaksCostsOnlyItselfAndSaysWhatBroke() {
        ModelException outage = new ModelException(Kind.RETRYABLE, "500", null);
        outage.addSuppressed(new LimitException(Limit.BUDGET, "no money for a retry"));
        List<BranchResult<String>> results = fanOut.run(List.of(
                new Branch<>("outage", () -> { throw outage; }),
                new Branch<>("refused", () -> { throw new LimitException(Limit.STEPS, "run r"); }),
                new Branch<>("bug", () -> { throw new IllegalStateException("oops"); }),
                new Branch<>("fine", () -> "fine")), new Limits(2, Duration.ofSeconds(5), Duration.ofSeconds(5)));

        assertThat(results.subList(0, 3)).extracting(result -> ((BranchResult.Failed<String>) result).failure())
                .containsExactly(
                        // sent and paid for, so not a refusal
                        new Failure(FailureKind.MODEL_ERROR, "500, and the run's budget limit refused a retry"),
                        new Failure(FailureKind.LIMIT_REFUSED, "the run's steps limit refused the call"),
                        new Failure(FailureKind.INTERNAL_ERROR, "java.lang.IllegalStateException: oops"));
        assertThat(results.getLast()).isInstanceOf(BranchResult.Done.class);
    }

    @Test
    void aFanOutWithoutARealLimitOrPlanIsRefused() {
        Duration second = Duration.ofSeconds(1);
        assertThatIllegalArgumentException().isThrownBy(() -> new Limits(0, second, second));
        assertThatIllegalArgumentException().isThrownBy(() -> new Limits(1, Duration.ZERO, second));
        assertThatIllegalArgumentException().isThrownBy(() -> new Limits(1, second, Duration.ofSeconds(-1)));
        assertThatIllegalArgumentException().isThrownBy(() -> new ReviewAggregator(0));
        assertThatIllegalArgumentException().isThrownBy(() -> Voter.ids(0));
        assertThatIllegalArgumentException().isThrownBy(() -> Coverage.of(List.of(), List.of(), 1));
        assertThatIllegalArgumentException().isThrownBy(() -> Coverage.of(List.of("a"), List.of(), 0));
    }

    /** Half a reply is the other place a call can be stuck: the headers are in, and the thread waits for the body. */
    @Test
    void aCallCutOffHalfwayThroughItsReplyStillHangsUp() throws Exception {
        CountDownLatch halfSent = new CountDownLatch(1);
        CountDownLatch hungUp = new CountDownLatch(1);
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            Thread.ofVirtual().start(() -> {
                try (Socket socket = server.accept()) {
                    socket.getInputStream().read();
                    socket.getOutputStream().write("""
                            HTTP/1.1 200 OK\r
                            Content-Type: application/json\r
                            Content-Length: 1000\r
                            \r
                            {"message": {"content": "Claus""".getBytes(StandardCharsets.US_ASCII));
                    halfSent.countDown();
                    while (socket.getInputStream().read() != -1) {
                        // the rest of the request
                    }
                } catch (IOException e) {
                    // reset: also gone
                }
                hungUp.countDown();
            });
            OllamaModel model = new OllamaModel(RestClient.builder(), JsonMapper.builder().build(),
                    "http://127.0.0.1:" + server.getLocalPort(), "qwen3.5:4b", 8192, Duration.ofSeconds(2),
                    Duration.ofMinutes(1));
            ModelRequest request = new ModelRequest("half", List.of(Message.user("Hi")), List.of(), 50, false, null,
                    null);

            List<BranchResult<ModelResponse>> results = fanOut.run(
                    List.of(new Branch<>("half", () -> model.complete(request))),
                    new Limits(1, Duration.ofSeconds(1), Duration.ofSeconds(5)));

            assertThat(halfSent.getCount()).as("the reply was on its way").isZero();
            assertThat(results.getFirst()).isInstanceOf(BranchResult.TimedOut.class);
            assertThat(hungUp.await(2, TimeUnit.SECONDS)).isTrue();
        }
    }
}
