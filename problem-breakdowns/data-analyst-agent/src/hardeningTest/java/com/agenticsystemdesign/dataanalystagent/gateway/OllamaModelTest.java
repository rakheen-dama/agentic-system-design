package com.agenticsystemdesign.dataanalystagent.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.agenticsystemdesign.dataanalystagent.gateway.ModelException.Kind;
import com.agenticsystemdesign.dataanalystagent.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.dataanalystagent.gateway.ModelResponse.Usage;
import com.agenticsystemdesign.dataanalystagent.run.Run;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The wire format, against a stub that answers like Ollama 0.40 does for qwen3.5:4b. */
class OllamaModelTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final ModelRequest REQUEST = new ModelRequest("test", List.of(Message.user("Hi")), 50, null, null);

    private final CountDownLatch called = new CountDownLatch(1);
    private volatile CountDownLatch mayAnswer = new CountDownLatch(0);
    private volatile int status = 200;
    private volatile String answer = "{\"message\": {\"content\": \"Hi\"}}";
    private volatile JsonNode sent;
    private HttpServer server;
    private OllamaModel model;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/chat", exchange -> {
            sent = JSON.readTree(exchange.getRequestBody().readAllBytes());
            called.countDown();
            try {
                mayAnswer.await();
            } catch (InterruptedException e) {
                throw new IOException(e);
            }
            byte[] body = answer.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        model = model("http://127.0.0.1:" + server.getAddress().getPort());
    }

    private static OllamaModel model(String baseUrl) {
        return new OllamaModel(RestClient.builder(), JSON, baseUrl, "qwen3.5:4b", 8192, Duration.ofSeconds(2),
                Duration.ofSeconds(30));
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void theRequestCarriesItsSchemaAndLimits() {
        JsonNode schema = JSON.readTree("{\"type\": \"object\"}");

        model.complete(new ModelRequest("test", List.of(Message.system("Be brief."), Message.user("A-1?"),
                Message.assistant("Found."), Message.user("And A-2?")), 77, schema, 0.0));

        assertThat(sent.path("model").asString()).isEqualTo("qwen3.5:4b");
        assertThat(sent.path("stream").asBoolean(true)).isFalse();
        assertThat(sent.path("think").asBoolean(true)).isFalse();
        assertThat(sent.path("format")).isEqualTo(schema);
        assertThat(sent.path("options")).isEqualTo(
                JSON.readTree("{\"num_ctx\": 8192, \"num_predict\": 77, \"temperature\": 0.0}"));
        assertThat(sent.path("messages")).isEqualTo(JSON.readTree("""
                [{"role": "system", "content": "Be brief."}, {"role": "user", "content": "A-1?"},
                 {"role": "assistant", "content": "Found."}, {"role": "user", "content": "And A-2?"}]"""));
    }

    @Test
    void theReplyCarriesItsUsageAndCountsAreNeverNegative() {
        answer = """
                {"message": {"content": "Hello"}, "done_reason": "stop", "prompt_eval_count": 12,
                 "prompt_eval_cached_count": 8, "eval_count": 30}""";
        ModelResponse reply = model.complete(REQUEST);
        assertThat(reply.usage()).isEqualTo(new Usage(12, 30, 8));
        assertThat(reply.finishReason()).isEqualTo(FinishReason.STOP);

        answer = """
                {"message": {"content": "Hel"}, "done_reason": "length", "prompt_eval_count": -50, "eval_count": -7,
                 "prompt_eval_cached_count": -3}""";
        ModelResponse cutOff = model.complete(REQUEST);
        assertThat(cutOff.finishReason()).isEqualTo(FinishReason.LENGTH);
        assertThat(cutOff.usage()).isEqualTo(new Usage(0, 0, 0));
    }

    @Test
    void anOutageMayPassAndARefusalDoesNot() {
        assertThat(failure(500, "{\"error\": \"model runner has unexpectedly stopped\"}")).isEqualTo(Kind.RETRYABLE);
        assertThat(failure(503, "busy")).isEqualTo(Kind.RETRYABLE);
        assertThat(failure(429, "slow down")).isEqualTo(Kind.RETRYABLE);
        assertThat(failure(200, "{\"message\": {\"cont")).as("cut off on the way").isEqualTo(Kind.RETRYABLE);
        assertThat(failure(404, "{\"error\": \"model not found\"}")).isEqualTo(Kind.REJECTED);
        server.stop(0);
        assertThat(failure(200, "")).as("nobody is listening").isEqualTo(Kind.RETRYABLE);
    }

    private Kind failure(int status, String answer) {
        this.status = status;
        this.answer = answer;
        return catchThrowableOfType(ModelException.class, () -> model.complete(REQUEST)).kind();
    }

    /** A failure is logged and can be read in the run's trace, and a base URL may hold a password. */
    @Test
    void aFailureNamesNoUrlAndQuotesNothingOllamaSaid() {
        Logger calls = (Logger) LoggerFactory.getLogger("llm.calls");
        ListAppender<ILoggingEvent> logged = new ListAppender<>();
        logged.start();
        calls.addAppender(logged);
        try {
            for (String host : List.of("127.0.0.1:1", "no_such_host")) { // a closed port; a name the client refuses
                Run run = new Run("secret", 1.00, 8);
                ModelGateway gateway = new ModelGateway(model("http://maya:s3cret@" + host), new Price(1, 1, 1), 8192,
                        new Retry(1, Duration.ofMillis(1), Duration.ofMillis(1)));

                ModelException failure = catchThrowableOfType(ModelException.class,
                        () -> gateway.complete(run, REQUEST));

                assertThat(failure).hasMessageStartingWith("no answer from Ollama (is it running?): ");
                assertThat(failure.getMessage() + run.trace() + logged.list).doesNotContain("maya", "s3cret", host);
            }
            assertThat(logged.list).hasSize(2);

            for (int code : new int[] {500, 400, 200}) { // an error body may repeat the prompt; at 200, no message in it
                status = code;
                answer = "{\"error\": \"can't parse: the question says MARKER\"}";
                Run run = new Run("quiet", 1.00, 8);
                ModelGateway gateway = new ModelGateway(model, new Price(1, 1, 1), 8192,
                        new Retry(1, Duration.ofMillis(1), Duration.ofMillis(1)));

                ModelException failure = catchThrowableOfType(ModelException.class,
                        () -> gateway.complete(run, REQUEST));

                assertThat(failure).hasMessage(code == 200 ? "no message in Ollama's answer" : "Ollama returned " + code);
                assertThat(failure.getMessage() + run.trace() + logged.list).doesNotContain("MARKER");
            }
        } finally {
            calls.detachAppender(logged);
        }
    }

    @Test
    void aGoodCallLeavesNeitherPromptNorReplyInTheLogOrTheTrace() {
        Logger calls = (Logger) LoggerFactory.getLogger("llm.calls");
        ListAppender<ILoggingEvent> logged = new ListAppender<>();
        logged.start();
        calls.addAppender(logged);
        try {
            answer = "{\"message\": {\"content\": \"REPLY-MARKER\"}, \"prompt_eval_count\": 5, \"eval_count\": 2}";
            Run run = new Run("quiet", 1.00, 8);
            ModelGateway gateway = new ModelGateway(model, new Price(1, 1, 1), 8192,
                    new Retry(1, Duration.ofMillis(1), Duration.ofMillis(1)));

            gateway.complete(run, new ModelRequest("test", List.of(Message.user("PROMPT-MARKER")), 50, null, null));

            assertThat(logged.list).hasSize(1);
            assertThat(run.trace() + logged.list.toString()).doesNotContain("MARKER");
        } finally {
            calls.detachAppender(logged);
        }
    }

    @Test
    void anInterruptedCallIsCancelledAndNotAnOutage() throws Exception {
        mayAnswer = new CountDownLatch(1);
        CompletableFuture<Kind> kind = new CompletableFuture<>();
        AtomicBoolean stillInterrupted = new AtomicBoolean();
        Thread caller = Thread.ofVirtual().start(() -> {
            kind.complete(failure(200, answer));
            stillInterrupted.set(Thread.currentThread().isInterrupted());
        });
        try {
            assertThat(called.await(10, TimeUnit.SECONDS)).isTrue();
            caller.interrupt();

            assertThat(kind.get(10, TimeUnit.SECONDS)).isEqualTo(Kind.CANCELLED);
            caller.join();
            assertThat(stillInterrupted).isTrue();
        } finally {
            mayAnswer.countDown();
        }
    }
}
