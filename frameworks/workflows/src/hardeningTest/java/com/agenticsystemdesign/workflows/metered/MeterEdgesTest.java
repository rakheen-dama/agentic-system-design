package com.agenticsystemdesign.workflows.metered;

import static com.agenticsystemdesign.workflows.Meters.client;
import static com.agenticsystemdesign.workflows.Meters.meter;
import static com.agenticsystemdesign.workflows.Meters.run;
import static dev.langchain4j.test.mock.MockChatModel.thatResponds;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.data.Offset.offset;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.agenticsystemdesign.workflows.ModelServer;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.exception.RateLimitException;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ResponseFormat;
import dev.langchain4j.model.chat.request.ResponseFormatType;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import dev.langchain4j.model.chat.request.json.JsonSchema;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.FinishReason;
import dev.langchain4j.model.output.TokenUsage;
import dev.langchain4j.test.mock.MockChatModel;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.Timeout.ThreadMode;
import org.slf4j.LoggerFactory;

class MeterEdgesTest {

    private static final Run.Call FREE = new Run.Call(Instant.EPOCH, "a", "m", 1, "OK", 0, 0, 0, 0);

    @Test
    void onlyALimitOrAServerErrorIsTriedAgainAndEveryAttemptIsPaid() throws Exception {
        for (var status : Map.of(400, 1, 401, 1, 404, 1, 429, 3, 500, 3, 503, 3).entrySet()) {
            try (ModelServer server = new ModelServer(request -> ModelServer.fails(status.getKey(), "x"))) {
                Run run = run();
                Throwable thrown = catchThrowable(() -> agent(client(server.url()), run).chat("x"));
                assertThat(thrown).isInstanceOf(ModelFailure.class).hasNoCause();
                assertThat(server.received).as("status " + status.getKey()).hasSize(status.getValue());
                assertThat(run.trace()).extracting(Run.Call::attempt)
                        .isEqualTo(List.of(1, 2, 3).subList(0, status.getValue()));
                assertThat(run.trace()).allSatisfy(call -> {
                    assertThat(call.outcome()).isEqualTo(thrown.getMessage());
                    assertThat(call.input()).isNull();
                    assertThat(call.costUsd()).isGreaterThan(0.00003);
                });
                assertThat(run.totals().costUsd()).isCloseTo(
                        run.trace().stream().mapToDouble(Run.Call::costUsd).sum(), offset(1e-12));
                for (int i = 1; i < run.trace().size(); i++) {
                    assertThat(Duration.between(run.trace().get(i - 1).at(), run.trace().get(i).at()))
                            .as("the pause before attempt " + (i + 1)).isGreaterThanOrEqualTo(Duration.ofMillis(500L * i));
                }
                assertNothingIsHeld(run);
            }
        }
    }

    /** The second pause would take a second, and 400 ms are left. */
    @Test
    void aPauseEndsWithTheRun() {
        Run run = run(1, Duration.ofMillis(900));
        long start = System.nanoTime();
        assertThat(catchThrowable(() ->
                agent(MockChatModel.thatFails(new RateLimitException("x")).thenRepeats(), run).chat("x"))).isNotNull();
        assertThat(run.totals().calls()).isGreaterThanOrEqualTo(2);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(1_450));
    }

    @Test
    void aCallerWhoLeavesInAPauseIsNotKept() throws Exception {
        MockChatModel model = MockChatModel.thatFails(new RateLimitException("x")).thenRepeats();
        Run run = run();
        Caller caller = new Caller(() -> agent(model, run).chat("x"));
        while (run.trace().isEmpty()) { // the first call is settled, and what follows is the pause
            Thread.sleep(5);
        }
        caller.leaves();
        assertThat(model.requests()).hasSize(1);
    }

    @Test
    void theClientsOwnTimeoutIsNamedAsOne() {
        assertThatThrownBy(() -> agent(MockChatModel.thatFails(new dev.langchain4j.exception.TimeoutException("x")), run())
                .chat("x")).hasMessage("TIMED_OUT (TimeoutException)");
    }

    /** Whatever the form then makes of half a reply, the trace says whose limit it was. */
    @Test
    void aReplyThatOurLimitCutOffSaysSo() {
        Run run = run();
        ChatResponse half = ChatResponse.builder().aiMessage(AiMessage.from("0.")).finishReason(FinishReason.LENGTH)
                .tokenUsage(new TokenUsage(100, 10)).build();
        assertThat(agent(thatResponds(half), run).chat("x")).isEqualTo("0.");
        assertThat(run.trace().getFirst().outcome()).isEqualTo("OK, but cut off at our limit");
        assertThat(run.totals().costUsd()).isCloseTo(0.000015, offset(1e-12));
    }

    @Test
    void everyCallIsLoggedWithItsRunItsModelAndItsTime() throws Exception {
        ListAppender<ILoggingEvent> log = new ListAppender<>();
        Logger logger = (Logger) LoggerFactory.getLogger(MeteredModel.class);
        Level before = logger.getLevel();
        logger.setLevel(Level.INFO);
        log.start();
        logger.addAppender(log);
        try (ModelServer server = new ModelServer(request -> {
            pause(50);
            return request.contains("break") ? ModelServer.fails(400, "x") : ModelServer.says("x");
        })) {
            MeteredModel model = agent(client(server.url()), run());
            model.chat("x");
            catchThrowable(() -> model.chat("break"));
        } finally {
            logger.detachAppender(log);
            logger.setLevel(before);
        }
        assertThat(log.list).extracting(ILoggingEvent::getLevel).containsExactly(Level.INFO, Level.ERROR);
        assertThat(log.list).allSatisfy(event -> assertThat(event.getFormattedMessage())
                .startsWith("test Call[").contains("agent=a, model=qwen3.5:4b, attempt=1, outcome=", "costUsd=")
                .containsPattern("ms=([5-9]\\d|\\d{3,})\\]"));
    }

    @Test
    void aServerThatRecoversIsAnswered() {
        MockChatModel model = MockChatModel.thatFails(new dev.langchain4j.exception.InternalServerException("x"))
                .thenResponds("Here.");
        Run run = run();
        assertThat(agent(model, run).chat("x")).isEqualTo("Here.");
        assertThat(run.trace()).extracting(Run.Call::outcome)
                .containsExactly("SERVER_ERROR (InternalServerException)", "OK");
    }

    @Test
    void aReplyCostsWhatItReportsAndTheWorstCaseIfItReportsNothing() {
        Run told = run();
        agent(thatResponds("x").withTokenUsage(new TokenUsage(100, 10)), told).chat("x");
        assertThat(told.totals().costUsd()).isCloseTo(0.000015, offset(1e-12));
        assertThat(told.trace().getFirst()).extracting(Run.Call::agent, Run.Call::input, Run.Call::output)
                .containsExactly("a", 100, 10);
        for (TokenUsage usage : new TokenUsage[] {null, new TokenUsage(), new TokenUsage(100, null)}) {
            Run run = run();
            assertThat(agent(thatResponds("kept").withTokenUsage(usage), run).chat("x")).isEqualTo("kept");
            assertThat(run.totals().costUsd()).as("300 bytes and 10 tokens at least").isGreaterThan(0.000035);
        }
        Run longer = run();
        meter(thatResponds("x"), longer).as("a", 1_000, 0.0).chat("x");
        assertThat(longer.totals().costUsd()).as("1,000 tokens may be written").isGreaterThan(0.0005);

        ChatRequest plain = ChatRequest.builder().messages(UserMessage.from("aaaaaaaaaa")).build();
        double cost = worstCase(plain);
        assertThat(worstCase(ChatRequest.builder().messages(UserMessage.from("ääääääääää")).build()) - cost)
                .as("ten bytes more, not letters").isCloseTo(10 * 0.10 / 1_000_000, offset(1e-12));
        assertThat(worstCase(plain.toBuilder().toolSpecifications(ToolSpecification.builder().name("cancel_the_booking")
                .build()).build())).as("a tool is sent too").isGreaterThan(cost + 18 * 0.10 / 1_000_000);
        assertThat(worstCase(plain.toBuilder().responseFormat(ResponseFormat.builder().type(ResponseFormatType.JSON)
                .jsonSchema(JsonSchema.builder().name("a_schema_with_a_name").rootElement(
                        JsonObjectSchema.builder().build()).build()).build()).build())).as("and so is a schema")
                .isGreaterThan(cost + 20 * 0.10 / 1_000_000);
    }

    @Test
    void aCallWithoutAReplyLimitIsNeverSent() {
        MockChatModel model = thatResponds("x").thenRepeats();
        for (int limit : new int[] {0, -1}) {
            assertThatThrownBy(() -> meter(model, run()).as("a", limit, 0.0).chat("x"))
                    .hasMessageContaining("reply limit");
        }
        assertThatThrownBy(() -> meter(model, run()).chat("x")).hasMessageContaining("reply limit");
        assertThat(model.requests()).isEmpty();
    }

    /** Claimed at once, not when the reply is there: two calls side by side can't both take the last money. */
    @Test
    void whatIsInFlightCountsAgainstTheBudget() {
        Run run = run(1, Duration.ofMinutes(1));
        run.reserve(0.6);
        assertThatThrownBy(() -> run.reserve(0.6)).isInstanceOf(Run.LimitReached.class);
        run.settle(0.6, FREE);
        run.reserve(0.6);
        assertThatThrownBy(() -> run.reserve(Double.NaN)).isInstanceOf(Run.LimitReached.class);
        assertThat(run.totals().calls()).isEqualTo(2);
    }

    @Test
    void aHundredRunsAtOncePayForTheirOwnCallsAndNoMore() throws Exception {
        MockChatModel model = thatResponds("x").withTokenUsage(new TokenUsage(100, 10)).thenRepeats();
        List<Run> runs = IntStream.range(0, 100).mapToObj(i -> run()).toList();
        CountDownLatch start = new CountDownLatch(1);
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Run run : runs) {
                for (int i = 0; i < 30; i++) { // ten more than a run may make
                    threads.submit(() -> {
                        start.await();
                        return agent(model, run).chat("x");
                    });
                }
            }
            start.countDown();
        }
        assertThat(model.requests()).hasSize(2_000);
        assertThat(runs).allSatisfy(run -> {
            assertThat(run.totals().calls()).isEqualTo(20);
            assertThat(run.trace()).hasSize(20);
            assertThat(run.totals().costUsd()).isCloseTo(20 * 0.000015, offset(1e-9));
        });
    }

    @Test
    void afterTheRunsTimeNothingIsSent() throws Exception {
        MockChatModel model = thatResponds("x");
        Run run = run(1, Duration.ofMillis(1));
        Thread.sleep(5);
        assertThatThrownBy(() -> agent(model, run).chat("x")).hasMessage("the run's time is up");
        assertThat(model.requests()).isEmpty();
    }

    /** A blank every 50 ms for ever: the client's own timeout never sees the end. */
    @Test
    @Timeout(value = 30, threadMode = ThreadMode.SEPARATE_THREAD)
    void aServerThatDripsIsHungUpOn() throws Exception {
        try (ModelServer server = new ModelServer(request -> ModelServer.neverEnds(50))) {
            Run run = run();
            MeteredModel model = meter(client(server.url()), run, Duration.ofMillis(500)).as("a", 10, 0.0);
            assertThatThrownBy(() -> model.chat("x")).hasMessage("TIMED_OUT (after 500 ms)");
            assertNothingIsHeld(run);
            for (int i = 0; i < 200 && server.hungUp.get() == 0; i++) {
                Thread.sleep(50);
            }
            assertThat(server.hungUp).hasValue(1);
        }
    }

    @Test
    void aCallerWhoLeavesPaysAndHoldsNothing() throws Exception {
        CountDownLatch asked = new CountDownLatch(1);
        MockChatModel model = thatResponds(request -> {
            asked.countDown();
            try {
                new CountDownLatch(1).await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return AiMessage.from("late");
        });
        Run run = run();
        Caller caller = new Caller(() -> agent(model, run).chat("x"));
        assertThat(asked.await(20, TimeUnit.SECONDS)).isTrue();
        caller.leaves();
        assertThat(run.totals().calls()).isEqualTo(1);
        assertThat(run.totals().costUsd()).isGreaterThan(0);
        assertNothingIsHeld(run);
    }

    @Test
    void onlyTheLastTwoHundredRunsAreRemembered() {
        Runs runs = new Runs(new AgentProperties(null, null,
                new AgentProperties.Limits(1, 1, Duration.ofSeconds(1))));
        List<Run> all = IntStream.range(0, 201).mapToObj(i -> runs.start()).toList();
        assertThat(runs.find(all.getFirst().id())).isEmpty();
        assertThat(runs.find(all.get(1).id())).contains(all.get(1));
    }

    @Test
    void limitsAndPricesAreNumbersAboveZero() {
        for (double bad : new double[] {0, -1, Double.NaN, Double.POSITIVE_INFINITY}) {
            assertThatThrownBy(() -> new AgentProperties.Price(bad, 1)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new AgentProperties.Price(1, bad)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> run(bad, Duration.ofSeconds(1))).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> run(1, Duration.ZERO)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Run("x", new AgentProperties.Limits(1, 0, Duration.ofSeconds(1))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** All that isn't spent can be claimed. */
    private static void assertNothingIsHeld(Run run) {
        assertThatCode(() -> run.reserve(1 - run.totals().costUsd() - 1e-9)).doesNotThrowAnyException();
    }

    private static double worstCase(ChatRequest request) {
        Run run = run();
        agent(thatResponds("x"), run).chat(request);
        return run.totals().costUsd();
    }

    private static void pause(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Somebody on a thread of their own who stops waiting. */
    private static final class Caller {
        private Throwable thrown;
        private boolean stillInterrupted;
        private final Thread thread;

        Caller(ThrowingCallable call) {
            thread = Thread.ofPlatform().start(() -> {
                thrown = catchThrowable(call);
                stillInterrupted = Thread.currentThread().isInterrupted();
            });
        }

        void leaves() throws InterruptedException {
            thread.interrupt();
            thread.join(20_000);
            assertThat(thrown).hasMessage("INTERRUPTED (the caller left)");
            assertThat(stillInterrupted).as("whoever comes next has to know").isTrue();
        }
    }

    private static MeteredModel agent(ChatModel client, Run run) {
        return meter(client, run).as("a", 10, 0.0);
    }
}
