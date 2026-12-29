package com.agenticsystemdesign.llmfundamentals.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.agenticsystemdesign.llmfundamentals.AgentProperties;
import com.agenticsystemdesign.llmfundamentals.budget.PriceTable;
import com.agenticsystemdesign.llmfundamentals.budget.RunBudget;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.LogLevel;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/** The key is never printed, whatever goes wrong: not by our exceptions, our log or the SDK. The keys are made up. */
@ExtendWith(OutputCaptureExtension.class)
class AnthropicKeyTest {

    private static final String KEY = "FAKE-key-for-a-test";
    private static final ModelRequest REQUEST = ModelRequest.of("r1", "test", List.of(Message.user("hi")));

    /** Claude's stream, cut off after some text. */
    private static final String CUT_OFF = """
            event: message_start
            data: {"type": "message_start", "message": {"id": "m", "type": "message", "role": "assistant", \
            "model": "claude-haiku-5-5", "content": [], "usage": {"input_tokens": 5, "output_tokens": 1}}}

            event: content_block_start
            data: {"type": "content_block_start", "index": 0, "content_block": {"type": "text", "text": ""}}

            event: content_block_delta
            data: {"type": "content_block_delta", "index": 0, "delta": {"type": "text_delta", "text": "Hel"}}

            """;

    private volatile int status;
    private volatile String answer;
    private HttpServer server;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            byte[] body = answer.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Retry-After", "3");
            exchange.getResponseHeaders().add("Content-Type",
                    status == 200 ? "text/event-stream" : "application/json");
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        System.setProperty("anthropic.baseUrl", "http://127.0.0.1:" + server.getAddress().getPort());
    }

    @AfterEach
    void stop() {
        server.stop(0);
        List.of("anthropic.baseUrl", "anthropic.apiKey", "anthropic.authToken").forEach(System::clearProperty);
    }

    /**
     * OkHttp refuses the header. Its error quotes the value of x-api-key, but not of Authorization, where the SDK puts
     * the key. The SDK prints that error if ANTHROPIC_LOG asks for it, as our Gradle build does for this test.
     */
    @ParameterizedTest
    @ValueSource(strings = {"anthropic.apiKey", "anthropic.authToken", "x-api-key"})
    void aKeyThatCannotBeAHeaderIsNeverPrintedAndNeverRetried(String credential, CapturedOutput output) {
        AnthropicModel model = modelWith(credential, KEY + "\r");
        RunBudget budget = new RunBudget(1.0, 10);
        var gateway = gateway(model, budget);

        for (ThrowingCallable call : List.<ThrowingCallable>of(() -> gateway.complete(REQUEST),
                () -> gateway.countTokens("r1", "hi"))) {
            Throwable failure = catchThrowable(call);
            assertNoPieceOfTheKey(printed(failure));
            assertThat(failure).hasMessageContaining("a character that a header can't");
        }
        assertThat(budget.totals("r1").orElseThrow().calls()).as("each tried once").isEqualTo(2);
        assertNoPieceOfTheKey(output.getAll());
        assertThat(output.getAll()).as("the SDK's own log").doesNotContain("Unexpected char");
    }

    /** Tried again while nobody has seen a word of it; charged its worst case once somebody has. */
    @Test
    void aStreamThatEndsTooEarlyIsNoAnswer() {
        status = 200;
        for (String nothing : List.of("", "<html>busy</html>")) {
            answer = nothing;
            RunBudget budget = new RunBudget(1.0, 10);
            assertThat(catchThrowable(() -> gateway(modelWith("anthropic.apiKey", KEY), budget).complete(REQUEST)))
                    .isInstanceOf(ModelUnavailableException.class).hasMessageContaining("gave up after 3 attempt(s)");
        }

        answer = CUT_OFF;
        RunBudget budget = new RunBudget(1.0, 10);
        assertThat(catchThrowable(() -> gateway(modelWith("anthropic.apiKey", KEY), budget).complete(REQUEST)))
                .isInstanceOf(ModelUnavailableException.class).hasMessageContaining("failed after streaming part");
        assertThat(budget.totals("r1").orElseThrow().calls()).isEqualTo(1);
        assertThat(budget.totals("r1").orElseThrow().costUsd()).isPositive();
    }

    /** A proxy can repeat the key it was sent, in an error or in a 200 that is no answer. */
    @Test
    void whatComesBackIsNotQuoted(CapturedOutput output) {
        AnthropicModel model = modelWith("anthropic.apiKey", KEY);

        status = 529;
        answer = error("overloaded_error", KEY + " is busy");
        ModelException busy = failure(model);
        assertThat(busy.status()).isEqualTo(529);
        assertThat(busy.retryable()).isTrue();
        assertThat(busy.retryAfter()).isEqualTo(Duration.ofSeconds(3));

        status = 401;
        answer = error(KEY, "invalid x-api-key: " + KEY);
        ModelException refused = failure(model);
        assertThat(refused.status()).isEqualTo(401);
        assertThat(refused.retryable()).isFalse();

        status = 200;
        answer = "event: message_start\ndata: {\"type\": \"message_start\", \"message\": \"" + KEY + "\"}\n\n";
        ModelException unreadable = failure(model);
        assertThat(unreadable.retryable()).isTrue();

        server.stop(0);
        ModelException nobodyThere = failure(modelWith("anthropic.apiKey", KEY)); // on a new connection
        assertThat(nobodyThere.retryable()).isTrue();
        assertNoPieceOfTheKey(output.getAll());
    }

    /** Ollama has no key, but its URL may hold a password: one that the client never sends, and that errors quote. */
    @Test
    void aPasswordInOllamasUrlIsNotPrinted() {
        for (String address : List.of("127.0.0.1:1", "[::1]:1/ollama", "no_such_host")) {
            for (String user : List.of("", "maya:s3cret@", "maya:s3cret@s3cret@")) {
                OllamaModel ollama = ollama("http://" + user + address);
                assertThat(printed(catchThrowable(() -> ollama.complete(REQUEST, ModelAdapter.StreamListener.NONE))))
                        .contains("http://" + address).doesNotContain("maya", "s3cret");
            }
        }
    }

    /** With an @ behind the host, nobody can tell a password with a / in it from a path: such a URL is refused. */
    @Test
    void anOllamaUrlThatMayHoldAPasswordElsewhereIsRefusedAndNotQuoted() {
        for (String url : List.of("http://maya:s3cret/s3cret@127.0.0.1:1", "http://maya:11/s3cret@127.0.0.1:1",
                "http://maya:11/a//s3cret@127.0.0.1:1", "maya:s3cret@127.0.0.1:1", "http://127.0.0.1:1/maya@s3cret")) {
            assertThat(printed(catchThrowable(() -> ollama(url)))).contains("Ollama's URL has an @")
                    .doesNotContain("maya", "s3cret");
        }
    }

    private static OllamaModel ollama(String url) {
        return new OllamaModel(RestClient.builder(), JsonMapper.shared(), url,
                "m", 8192, Duration.ofSeconds(1), Duration.ofSeconds(1), Duration.ofSeconds(1));
    }

    /** The SDK can fail before there is a request: here a token stands where the name of its active profile belongs. */
    @Test
    void aClientThatCannotBeMadeDoesNotQuoteItsSettings(@TempDir Path home) throws IOException {
        Path settings = Files.createDirectories(home.resolve(".config/anthropic"));
        Files.writeString(settings.resolve("active_config"), KEY + "\0x"); // a path with a NUL is refused, and quoted
        String before = System.setProperty("user.home", home.toString());
        try {
            Throwable failure = catchThrowable(
                    () -> AnthropicModel.fromEnv("claude-haiku-5-5", 32768, Duration.ofSeconds(5), JsonMapper.shared()));
            assertThat(failure).isInstanceOf(ModelException.class).hasMessageContaining("client can't be made");
            assertNoPieceOfTheKey(printed(failure));
        } finally {
            System.setProperty("user.home", before);
        }
    }

    private static ModelGateway gateway(AnthropicModel model, RunBudget budget) {
        return new DefaultModelGateway(model, budget,
                new PriceTable(Map.of("claude-haiku-5-5", new AgentProperties.Price(0.1, 0.5, 0.01, 0.125, ""))),
                new AgentProperties.Retry(3, Duration.ZERO, Duration.ZERO), wait -> { });
    }

    private static AnthropicModel modelWith(String credential, String value) {
        if (credential.equals("x-api-key")) { // a header of one's own, as ANTHROPIC_CUSTOM_HEADERS can set it
            var client = AnthropicOkHttpClient.builder().putHeader(credential, value).logLevel(LogLevel.OFF)
                    .baseUrl(System.getProperty("anthropic.baseUrl")).maxRetries(0).build();
            return new AnthropicModel(client, JsonMapper.shared(), "claude-haiku-5-5", 32768);
        }
        System.setProperty(credential, value);
        return AnthropicModel.fromEnv("claude-haiku-5-5", 32768, Duration.ofSeconds(5), JsonMapper.shared());
    }

    private static ModelException failure(AnthropicModel model) {
        Throwable failure = catchThrowable(() -> model.complete(REQUEST, ModelAdapter.StreamListener.NONE));
        assertNoPieceOfTheKey(printed(failure));
        assertThat(failure).isInstanceOf(ModelException.class);
        return (ModelException) failure;
    }

    private static String error(String type, String message) {
        return "{\"type\": \"error\", \"error\": {\"type\": \"%s\", \"message\": \"%s\"}}".formatted(type, message);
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
}
