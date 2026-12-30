package com.agenticsystemdesign.codeexecution.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.agenticsystemdesign.codeexecution.gateway.ModelException.Kind;
import com.agenticsystemdesign.codeexecution.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.codeexecution.gateway.ModelResponse.Usage;
import com.agenticsystemdesign.codeexecution.run.LimitException;
import com.agenticsystemdesign.codeexecution.run.Run;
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
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Claude's wire format, through the real SDK, against a stub on this machine: no key and no network. */
@ExtendWith(OutputCaptureExtension.class)
class AnthropicModelTest {

    private static final String KEY = "FAKE-key-for-a-test";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final ToolDefinition TOOL = new ToolDefinition("get_customer", "One customer.", JSON.readTree("""
            {"type": "object", "properties": {"customer": {"type": "string"}}, "required": ["customer"]}"""));
    private static final String REPLY = """
            {"id": "msg_1", "type": "message", "role": "assistant", "model": "claude-haiku-5-5",
             "content": [{"type": "text", "text": "I look."},
                         {"type": "tool_use", "id": "toolu_2", "name": "get_customer", "input": {"customer": "C-287"}}],
             "stop_reason": "%s", "stop_sequence": null,
             "usage": {"input_tokens": 20, "cache_read_input_tokens": 900, "cache_creation_input_tokens": 5,
                       "output_tokens": 70}}""";

    private static final ModelRequest REQUEST = new ModelRequest("test",
            List.of(Message.system("Answer Ines."), Message.user("Who?")), List.of(), 500, false, null, null);

    private final AtomicInteger calls = new AtomicInteger();
    private volatile int status = 200;
    private volatile String answer = REPLY.formatted("tool_use");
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
        model = new AnthropicModel(KEY, "http://127.0.0.1:" + server.getAddress().getPort(),
                "claude-haiku-5-5", Duration.ofSeconds(10), JSON);
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    /** The results of one turn's calls go back together, and an empty turn of the model's isn't sent empty. */
    @Test
    void theRequestAndTheReplyMatchTheApi() {
        ToolCall one = new ToolCall("toolu_0", "get_customer", JSON.readTree("{\"customer\": \"C-1\"}"), "");
        ToolCall two = new ToolCall("toolu_1", "get_customer", null, "[]");
        ModelResponse reply = model.complete(new ModelRequest("test", List.of(Message.system("Answer Ines."),
                Message.user("Who?"), Message.assistant("", List.of(one, two)), Message.toolResult(one, "refused"),
                Message.toolResult(two, "refused too"), Message.assistant(""), Message.user("Again.")), List.of(TOOL), 500,
                false, null, 0.0));

        assertThat(sent.path("model").asString()).isEqualTo("claude-haiku-5-5");
        assertThat(sent.path("max_tokens").asInt()).isEqualTo(500);
        assertThat(sent.path("system").asString()).isEqualTo("Answer Ines.");
        assertThat(sent.at("/thinking/type").asString()).isEqualTo("disabled");
        assertThat(sent.has("temperature")).as("Claude Haiku 5.5 refuses one").isFalse();
        assertThat(sent.toString()).as("no cache writes to price").doesNotContain("cache_control");
        assertThat(sent.path("messages")).isEqualTo(JSON.readTree("""
                [{"role": "user", "content": "Who?"},
                 {"role": "assistant", "content": [
                    {"type": "tool_use", "id": "toolu_0", "name": "get_customer", "input": {"customer": "C-1"}},
                    {"type": "tool_use", "id": "toolu_1", "name": "get_customer", "input": {}}]},
                 {"role": "user", "content": [
                    {"type": "tool_result", "tool_use_id": "toolu_0", "content": "refused"},
                    {"type": "tool_result", "tool_use_id": "toolu_1", "content": "refused too"}]},
                 {"role": "assistant", "content": [{"type": "text", "text": "(empty)"}]},
                 {"role": "user", "content": "Again."}]"""));
        assertThat(sent.at("/tools/0/name").asString()).isEqualTo("get_customer");
        assertThat(sent.at("/tools/0/input_schema/properties")).isEqualTo(TOOL.parameters().path("properties"));
        assertThat(sent.at("/tools/0/input_schema/required")).isEqualTo(TOOL.parameters().path("required"));

        assertThat(reply.content()).isEqualTo("I look.");
        assertThat(reply.toolCalls()).singleElement().satisfies(call -> {
            assertThat(call.id() + " " + call.name()).isEqualTo("toolu_2 get_customer");
            assertThat(call.arguments()).isEqualTo(JSON.readTree("{\"customer\": \"C-287\"}"));
        });
        assertThat(reply.usage()).as("uncached, cache reads and cache writes together")
                .isEqualTo(new Usage(925, 70, 900, 0));
        assertThat(reply.finishReason()).isEqualTo(FinishReason.TOOL_CALLS);

        answer = REPLY.formatted("max_tokens");
        assertThat(model.complete(REQUEST).finishReason()).as("cut off: no call of it may run")
                .isEqualTo(FinishReason.LENGTH);
        assertThat(model.estimateInput(REQUEST)).isGreaterThanOrEqualTo((int) (1.6 * TokenEstimator.estimate(REQUEST)));
    }

    /** Half an answer would be graded as a wrong one, and half a program would run. */
    @Test
    void onlyAReplyThatClaudeFinishedIsAnAnswer() {
        for (String whole : List.of("end_turn", "stop_sequence")) {
            answer = REPLY.formatted(whole);
            assertThat(model.complete(REQUEST).finishReason()).as(whole).isEqualTo(FinishReason.STOP);
        }
        for (String cutOff : List.of("max_tokens", "model_context_window_exceeded")) {
            answer = REPLY.formatted(cutOff);
            assertThat(model.complete(REQUEST).finishReason()).as(cutOff).isEqualTo(FinishReason.LENGTH);
        }
        for (String unfinished : List.of("refusal", "pause_turn", "a_reason_of_next_year")) {
            answer = REPLY.formatted(unfinished);
            assertThat(catchThrowableOfType(ModelException.class, () -> model.complete(REQUEST))).as(unfinished)
                    .hasMessageStartingWith(unfinished.equals("refusal") ? "Claude refused" : "Claude stopped")
                    .extracting(ModelException::kind).isEqualTo(Kind.REJECTED);
        }
        answer = REPLY.replace("\"%s\"", "null");
        assertThat(kind()).isEqualTo(Kind.REJECTED);
    }

    @Test
    void theGatewayReservesWithClaudesOwnEstimate() {
        int justTooSmall = model.estimateInput(REQUEST) + 500 - 1;
        ModelGateway gateway = new ModelGateway(model, new Price(0.10, 0.50, 0.01), justTooSmall,
                new Retry(1, Duration.ZERO, Duration.ZERO));
        Run run = new Run("run", 1.00, 8);
        assertThatThrownBy(() -> gateway.complete(run, REQUEST)).isInstanceOf(LimitException.class);
        assertThat(run.trace().getFirst().data()).as("real money says so").containsEntry("dollars", "billed");
        assertThat(calls).hasValue(0);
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

    /** An answer can repeat the prompt, or, from a proxy, the key it was sent. A stack trace has the causes too. */
    @Test
    void aFailureQuotesNothingAndNamesNoUrl() {
        status = 400;
        answer = """
                {"type": "error", "error": {"type": "invalid_request_error", "message": "%s: Who?"}}"""
                .formatted(KEY);
        assertThat(message()).isEqualTo("Claude returned 400 INVALID_REQUEST_ERROR");
        answer = KEY + " is wrong";
        assertThat(message()).isEqualTo("Claude returned 400");
        status = 200;
        answer = "{\"content\": \"" + KEY + "\"}";
        assertThat(message()).startsWith("no answer from Claude: ");

        server.stop(0);
        assertThat(message()).startsWith("no answer from Claude: ").doesNotContain("127.0.0.1").hasSizeLessThan(80);
    }

    /** The SDK refuses to put it in a header, and that is a failed call like any other. */
    @Test
    void aKeyWithAStrayLineBreakIsAFailedCallAndIsNotPrinted(CapturedOutput output) {
        model = new AnthropicModel(KEY + "\r", "http://127.0.0.1:" + server.getAddress().getPort(), "claude-haiku-5-5",
                Duration.ofSeconds(10), JSON);
        ModelException failure = catchThrowableOfType(ModelException.class, () -> model.complete(REQUEST));
        assertThat(failure.kind()).as("sending it again can't help").isEqualTo(Kind.REJECTED);
        assertThat(failure).hasMessageStartingWith("Claude: the request can't be sent: ").hasNoCause();
        assertNoPieceOfTheKey(printed(failure));

        Run run = new Run("run", 1.00, 8);
        ModelGateway gateway = new ModelGateway(model, new Price(0.10, 0.50, 0.01), 8192,
                new Retry(3, Duration.ofMillis(1), Duration.ofMillis(2)));
        assertThatThrownBy(() -> gateway.complete(run, REQUEST)).isInstanceOf(ModelException.class);
        assertThat(run.totals().calls()).as("one try, paid for once, not three").isEqualTo(1);
        assertThat(calls).hasValue(0);
        assertNoPieceOfTheKey(run.trace() + output.getAll());
        assertThat(output.getAll()).as("the SDK's own log, which our build asks for").doesNotContain("Unexpected char");
    }

    private String message() {
        ModelException failure = catchThrowableOfType(ModelException.class, () -> model.complete(REQUEST));
        assertNoPieceOfTheKey(printed(failure));
        return failure.getMessage();
    }

    /** Causes and suppressed exceptions included. */
    private static String printed(Throwable failure) {
        StringWriter text = new StringWriter();
        failure.printStackTrace(new PrintWriter(text));
        return text.toString();
    }

    private static void assertNoPieceOfTheKey(String text) {
        for (int i = 0; i + 8 <= KEY.length(); i++) {
            assertThat(text).doesNotContain(KEY.substring(i, i + 8));
        }
    }

    /** A schema or thinking that is asked for and not sent would change what is measured. */
    @Test
    void whatTheAdapterCannotSendIsRefused() {
        for (ModelRequest other : List.of(
                new ModelRequest("test", REQUEST.messages(), List.of(), 50, true, null, null),
                new ModelRequest("test", REQUEST.messages(), List.of(), 50, false, TOOL.parameters(), null))) {
            assertThatIllegalArgumentException().isThrownBy(() -> model.complete(other));
        }
        assertThat(calls).hasValue(0);
    }

    private Kind failure(int status, String type) {
        this.status = status;
        this.answer = "{\"type\": \"error\", \"error\": {\"type\": \"%s\", \"message\": \"no\"}}".formatted(type);
        return kind();
    }

    private Kind kind() {
        return catchThrowableOfType(ModelException.class, () -> model.complete(REQUEST)).kind();
    }
}
