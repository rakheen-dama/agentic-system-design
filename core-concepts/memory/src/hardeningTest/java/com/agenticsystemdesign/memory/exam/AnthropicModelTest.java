package com.agenticsystemdesign.memory.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.agenticsystemdesign.memory.gateway.AgentProperties;
import com.agenticsystemdesign.memory.gateway.Message;
import com.agenticsystemdesign.memory.gateway.ModelAdapter;
import com.agenticsystemdesign.memory.gateway.ModelException;
import com.agenticsystemdesign.memory.gateway.ModelException.Kind;
import com.agenticsystemdesign.memory.gateway.ModelGateway;
import com.agenticsystemdesign.memory.gateway.ModelRequest;
import com.agenticsystemdesign.memory.gateway.ModelResponse;
import com.agenticsystemdesign.memory.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.memory.gateway.ModelResponse.Usage;
import com.agenticsystemdesign.memory.gateway.Price;
import com.agenticsystemdesign.memory.gateway.Retry;
import com.agenticsystemdesign.memory.gateway.TokenEstimator;
import com.agenticsystemdesign.memory.run.LimitException;
import com.agenticsystemdesign.memory.run.Run;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Claude's wire format, through the real SDK, against a stub on this machine: no key and no network. */
@ExtendWith(OutputCaptureExtension.class)
class AnthropicModelTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String REPLY = """
            {"id": "msg_1", "type": "message", "role": "assistant", "model": "claude-haiku-5-5",
             "content": [{"type": "text", "text": "Lane"}],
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
                "claude-haiku-5-5", Duration.ofSeconds(10), JSON);
    }

    /** The build sets ANTHROPIC_LOG for the tests, and the SDK would then print what it sends and why it failed. */
    @Test
    void theSdkPrintsNothingPastOurOwnExceptions(CapturedOutput output) {
        var refused = new AnthropicModel("FAKE-key-for-a-test\r", "http://127.0.0.1:1", "claude-haiku-5-5",
                Duration.ofSeconds(1), JSON);

        catchThrowableOfType(ModelException.class, () -> refused.complete(request()));

        assertThat(output.getAll()).doesNotContain("FAKE", "Unexpected char");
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
        assertThat(sent.path("system").asString()).isEqualTo("Keep the file.");
        assertThat(sent.path("messages")).isEqualTo(JSON.readTree("""
                [{"role": "user", "content": "Where?"}]"""));
        assertThat(sent.at("/thinking/type").asString()).isEqualTo("disabled");
        assertThat(sent.has("temperature")).as("Claude Haiku 5.5 refuses one").isFalse();
        assertThat(sent.toString()).as("no cache writes to price").doesNotContain("cache_control");

        assertThat(reply.content()).isEqualTo("Lane");
        assertThat(reply.usage()).as("uncached, cache reads and cache writes together")
                .isEqualTo(new Usage(925, 70, 900));
        assertThat(reply.finishReason()).isEqualTo(FinishReason.STOP);

        answer = REPLY.formatted("max_tokens");
        assertThat(model.complete(request()).finishReason()).isEqualTo(FinishReason.LENGTH);
        answer = REPLY.formatted("refusal");
        assertThat(model.complete(request()).finishReason()).as("no whole reply either").isEqualTo(FinishReason.OTHER);
    }

    @Test
    void theGatewayReservesWithClaudesOwnEstimate() {
        int justTooSmall = model.estimateInput(request()) + 500 - 1;
        ModelGateway gateway = new ModelGateway(model, new Price(0.10, 0.50, 0.01), justTooSmall,
                new Retry(1, Duration.ZERO, Duration.ZERO));
        Run run = new Run("run", 1.00, 8);
        assertThatThrownBy(() -> gateway.complete(run, request())).isInstanceOf(LimitException.class);
        assertThat(calls).hasValue(0);
        assertThat(model.estimateInput(request())).as("Claude's tokens are shorter")
                .isGreaterThan((int) (1.5 * TokenEstimator.estimate(request())));
    }

    @Test
    void anOverloadedClaudeIsAnOutageAndARefusedRequestIsNot() {
        assertThat(failure(529, "overloaded_error")).isEqualTo(Kind.RETRYABLE);
        assertThat(failure(429, "rate_limit_error")).isEqualTo(Kind.RETRYABLE);
        assertThat(failure(500, "api_error")).isEqualTo(Kind.RETRYABLE);
        assertThat(failure(408, "?")).as("a timeout, whatever a proxy says about it").isEqualTo(Kind.RETRYABLE);
        assertThat(failure(409, "?")).isEqualTo(Kind.RETRYABLE);
        assertThat(failure(400, "invalid_request_error")).isEqualTo(Kind.REJECTED);
        assertThat(failure(401, "authentication_error")).isEqualTo(Kind.REJECTED);
        assertThat(calls).as("the SDK doesn't retry behind the gateway's back").hasValue(7);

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
                {"type": "error", "error": {"type": "invalid_request_error", "message": "sk-ant-MADE_UP: Where?"}}""";
        assertThat(message()).isEqualTo("Claude returned 400 INVALID_REQUEST_ERROR");
        assertThat(stackTrace()).as("Gradle prints the causes too").doesNotContain("sk-ant-MADE_UP");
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
                Duration.ofSeconds(10), JSON);
        ModelException failure = catchThrowableOfType(ModelException.class, () -> model.complete(request()));
        assertThat(failure.kind()).as("sending it again can't help").isEqualTo(Kind.REJECTED);
        assertThat(failure.getMessage()).startsWith("Claude: the request can't be sent: ").doesNotContain("made-up");
        assertThat(stackTrace()).as("Gradle prints the causes too").doesNotContain("made-up");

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

    private String stackTrace() {
        StringWriter printed = new StringWriter();
        catchThrowableOfType(ModelException.class, () -> model.complete(request()))
                .printStackTrace(new PrintWriter(printed));
        return printed.toString();
    }

    /** Claude refuses a schema without additionalProperties: false, and one with maxItems. */
    @Test
    void aSchemaIsSentTheWayClaudeWantsIt() {
        model.complete(new ModelRequest("test", List.of(Message.user("Hi")), 50, JSON.readTree("""
                {"type": "object", "required": ["found"], "properties": {"found": {"type": "array", "maxItems": 5,
                 "items": {"type": "object", "properties": {"line": {"type": "integer"}}, "required": ["line"]}}}}"""),
                null));
        assertThat(sent.at("/output_config/format/type").asString()).isEqualTo("json_schema");
        assertThat(sent.at("/output_config/format/schema")).isEqualTo(JSON.readTree("""
                {"type": "object", "required": ["found"], "additionalProperties": false, "properties": {"found":
                 {"type": "array", "items": {"type": "object", "properties": {"line": {"type": "integer"}},
                  "required": ["line"], "additionalProperties": false}}}}"""));
    }

    /** Real money needs the exam's own switch: a key in the environment, or a provider's name, is not enough. */
    @Test
    void onlyTheExamsSwitchPutsClaudeInTheChair() {
        Price price = new Price(0.10, 0.50, 0.01);
        ApplicationContextRunner exam = new ApplicationContextRunner().withUserConfiguration(MemoryLiveTest.Haiku.class)
                .withBean(JsonMapper.class, () -> JSON).withBean(AgentProperties.class, () -> new AgentProperties(
                        new AgentProperties.ModelSettings("ollama", "qwen3.5:4b", 8192, price), null, 0.02, 120, null,
                        Duration.ofSeconds(1), null)).withPropertyValues("ANTHROPIC_API_KEY=not-a-real-key",
                                "AGENT_MODEL_PROVIDER=anthropic");
        exam.run(context -> assertThat(context).doesNotHaveBean(ModelAdapter.class));
        exam.withPropertyValues("MEMORY_EXAM=haiku").run(context ->
                assertThat(context.getBean(ModelAdapter.class).model()).isEqualTo("claude-haiku-5-5"));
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
        return new ModelRequest("test", List.of(Message.system("Keep the file."), Message.user("Where?")), 500, null,
                0.0);
    }
}
