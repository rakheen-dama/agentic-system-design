package com.agenticsystemdesign.dataanalystagent.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.agenticsystemdesign.dataanalystagent.gateway.ModelException.Kind;
import com.agenticsystemdesign.dataanalystagent.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.dataanalystagent.gateway.ModelResponse.Usage;
import com.agenticsystemdesign.dataanalystagent.run.LimitException;
import com.agenticsystemdesign.dataanalystagent.run.Run;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Claude's wire format, through the real SDK, against a stub on this machine: no key and no network. */
class AnthropicModelTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String REPLY = """
            {"id": "msg_1", "type": "message", "role": "assistant", "model": "claude-haiku-5-5",
             "content": [{"type": "text", "text": "SELECT 1"}],
             "stop_reason": "%s", "stop_sequence": null,
             "usage": {"input_tokens": 20, "cache_read_input_tokens": 900, "cache_creation_input_tokens": 5,
                       "output_tokens": 70}}""";

    private final AtomicInteger calls = new AtomicInteger();
    private volatile int status = 200;
    private volatile String answer = REPLY.formatted("end_turn");
    private volatile JsonNode sent;
    private HttpServer server;
    private AnthropicModel model;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/messages", exchange -> {
            calls.incrementAndGet();
            sent = JSON.readTree(exchange.getRequestBody().readAllBytes());
            byte[] body = answer.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        model = new AnthropicModel("not-a-real-key", "http://127.0.0.1:" + server.getAddress().getPort(),
                "claude-haiku-5-5", Duration.ofSeconds(10));
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void theRequestAndUsageMatchTheApi() {
        ModelResponse reply = model.complete(request());

        assertThat(sent.path("model").asString()).isEqualTo("claude-haiku-5-5");
        assertThat(sent.path("max_tokens").asInt()).isEqualTo(500);
        assertThat(sent.path("system").asString()).isEqualTo("Write SQL.");
        assertThat(sent.path("messages")).isEqualTo(JSON.readTree("""
                [{"role": "user", "content": "Takings?"}, {"role": "assistant", "content": "SELECT x"},
                 {"role": "user", "content": "PostgreSQL refused it."}]"""));
        assertThat(sent.at("/thinking/type").asString()).isEqualTo("disabled");
        assertThat(sent.has("temperature")).as("Claude Haiku 5.5 refuses one").isFalse();
        assertThat(sent.toString()).as("no cache writes to price").doesNotContain("cache_control");

        assertThat(reply.content()).isEqualTo("SELECT 1");
        assertThat(reply.usage()).as("uncached, cache reads and cache writes together")
                .isEqualTo(new Usage(925, 70, 900, 0));
        assertThat(reply.finishReason()).isEqualTo(FinishReason.STOP);

        answer = REPLY.formatted("max_tokens");
        assertThat(model.complete(request()).finishReason()).isEqualTo(FinishReason.LENGTH);
    }

    @Test
    void theGatewayReservesWithClaudesOwnEstimate() {
        int justTooSmall = model.estimateInput(request()) + 500 - 1;
        ModelGateway gateway = new ModelGateway(model, new Price(0.10, 0.50, 0.01), justTooSmall,
                new Retry(1, Duration.ZERO, Duration.ZERO));
        Run run = new Run("run", 1.00, 8);
        assertThatThrownBy(() -> gateway.complete(run, request())).isInstanceOf(LimitException.class);
        assertThat(run.trace().getFirst().data()).as("real money says so").containsEntry("dollars", "billed");
        assertThat(calls).hasValue(0);
        assertThat(model.estimateInput(request())).as("Claude's tokens are shorter")
                .isGreaterThan((int) (1.5 * TokenEstimator.estimate(request())));
    }

    @Test
    void anOverloadedClaudeIsAnOutageAndARefusedRequestIsNot() {
        assertThat(failure(529, "overloaded_error")).isEqualTo(Kind.RETRYABLE);
        assertThat(failure(429, "rate_limit_error")).isEqualTo(Kind.RETRYABLE);
        assertThat(failure(500, "api_error")).isEqualTo(Kind.RETRYABLE);
        assertThat(failure(400, "invalid_request_error")).isEqualTo(Kind.REJECTED);
        assertThat(failure(401, "authentication_error")).isEqualTo(Kind.REJECTED);
        assertThat(calls).as("the SDK doesn't retry behind the gateway's back").hasValue(5);

        status = 200;
        answer = "{\"id\": \"msg_1\"}";
        assertThat(kind()).as("an answer without content").isEqualTo(Kind.RETRYABLE);
        server.stop(0);
        assertThat(kind()).as("nobody is listening").isEqualTo(Kind.RETRYABLE);

        Thread.currentThread().interrupt();
        Kind interrupted = kind();
        assertThat(Thread.interrupted()).as("the caller can still see the interrupt").isTrue();
        assertThat(interrupted).isEqualTo(Kind.CANCELLED);
    }

    /** An answer can repeat the prompt, or, from a proxy, the key it was sent. */
    @Test
    void aFailureQuotesNothingAndNamesNoUrl() {
        status = 400;
        answer = """
                {"type": "error", "error": {"type": "invalid_request_error", "message": "sk-ant-MADE_UP: Takings?"}}""";
        assertThat(message()).isEqualTo("Claude returned 400 INVALID_REQUEST_ERROR");
        answer = "not-a-real-key is wrong";
        assertThat(message()).isEqualTo("Claude returned 400");

        server.stop(0);
        assertThat(message()).startsWith("no answer from Claude: ").doesNotContain("127.0.0.1", "not-a-real-key")
                .hasSizeLessThan(80);
    }

    /** The SDK refuses to put it in a header, and that is a failed call like any other. */
    @Test
    void aKeyWithAStrayLineBreakIsAFailedCall() {
        model = new AnthropicModel("made-up\r", "http://127.0.0.1:" + server.getAddress().getPort(), "claude-haiku-5-5",
                Duration.ofSeconds(10));
        ModelException failure = catchThrowableOfType(ModelException.class, () -> model.complete(request()));
        assertThat(failure.kind()).as("sending it again can't help").isEqualTo(Kind.REJECTED);
        assertThat(failure.getMessage()).startsWith("Claude: the request can't be sent: ").doesNotContain("made-up");

        Run run = new Run("run", 1.00, 8);
        ModelGateway gateway = new ModelGateway(model, new Price(0.10, 0.50, 0.01), 8192,
                new Retry(3, Duration.ofMillis(1), Duration.ofMillis(2)));
        assertThatThrownBy(() -> gateway.complete(run, request())).isInstanceOf(ModelException.class);
        assertThat(run.totals().calls()).as("one try, paid for once, not three").isEqualTo(1);
        assertThat(calls).hasValue(0);
    }

    private String message() {
        return catchThrowableOfType(ModelException.class, () -> model.complete(request())).getMessage();
    }

    @Test
    void whatItCannotSendIsRefusedInsteadOfDropped() {
        List<Message> hi = List.of(Message.user("Hi"));
        JsonNode schema = JSON.readTree("{\"type\": \"object\"}");
        for (ModelRequest request : List.of(
                new ModelRequest("test", hi, List.of(new ToolDefinition("a", "A.", schema)), 50, false, null, null),
                new ModelRequest("test", hi, List.of(), 50, false, schema, null),
                new ModelRequest("test", hi, List.of(), 50, true, null, null))) {
            assertThatIllegalArgumentException().isThrownBy(() -> model.complete(request));
        }
        assertThat(calls).hasValue(0);
    }

    private Kind failure(int status, String type) {
        this.status = status;
        this.answer = "{\"type\": \"error\", \"error\": {\"type\": \"%s\", \"message\": \"no\"}}".formatted(type);
        return kind();
    }

    private Kind kind() {
        return catchThrowableOfType(ModelException.class, () -> model.complete(request())).kind();
    }

    private static ModelRequest request() {
        return new ModelRequest("test", List.of(Message.system("Write SQL."), Message.user("Takings?"),
                Message.assistant("SELECT x"), Message.user("PostgreSQL refused it.")), List.of(), 500, false, null, 0.0);
    }
}
