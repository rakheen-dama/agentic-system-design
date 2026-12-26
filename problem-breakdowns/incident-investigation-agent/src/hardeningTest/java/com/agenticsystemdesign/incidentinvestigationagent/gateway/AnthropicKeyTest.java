package com.agenticsystemdesign.incidentinvestigationagent.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.agenticsystemdesign.incidentinvestigationagent.AgentProperties;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.LogLevel;
import com.sun.net.httpserver.HttpServer;
import io.temporal.common.converter.GlobalDataConverter;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.json.JsonMapper;

/** The key is never printed, whatever goes wrong: not by our exceptions, our log or the SDK. The keys are made up. */
@ExtendWith(OutputCaptureExtension.class)
class AnthropicKeyTest {

    private static final String KEY = "FAKE-key-for-a-test";
    private static final ModelRequest REQUEST = ModelRequest.of("call-1", List.of(Message.user("hi")), List.of(), 100);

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
        var claude = new AgentProperties.RoleModel("anthropic", "claude-haiku-5-5", false, null,
                null, null, null, null);
        var everyRole = Arrays.stream(Role.values()).collect(Collectors.toMap(Role::key, role -> claude));
        BudgetLedger budgets = mock(BudgetLedger.class);
        var gateway = new ModelGateway(ModelRoutes.build("claude", Map.of("claude", everyRole), role -> model, true,
                new AgentProperties.Context(8192, 6000, 4000, 500, 500)), budgets,
                new PriceTable(Map.of("claude-haiku-5-5", new AgentProperties.Price(0.1, 0.5, 0.01, 0.125, ""))),
                new AgentProperties.Retry(3, Duration.ZERO, Duration.ZERO), id -> "claude");

        Throwable failure = catchThrowable(() -> gateway.call(Role.LEAD, "r1", "test", REQUEST));

        assertNoPieceOfTheKey(printed(failure));
        // What Temporal would keep in its history.
        assertNoPieceOfTheKey(GlobalDataConverter.get().exceptionToFailure(failure).toString());
        assertThat(failure).isInstanceOf(ModelUnavailableException.class)
                .hasMessageContaining("a character that a header can't");
        verify(budgets).reserve(any(), anyDouble()); // tried once
        assertNoPieceOfTheKey(output.getAll());
        assertThat(output.getAll()).as("the SDK's own log").doesNotContain("Unexpected char");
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
        assertThat(unreadable.maybeBilled()).isTrue();

        server.stop(0);
        ModelException nobodyThere = failure(modelWith("anthropic.apiKey", KEY)); // on a new connection
        assertThat(nobodyThere.retryable()).isTrue();
        assertThat(nobodyThere.maybeBilled()).isFalse();
        assertNoPieceOfTheKey(output.getAll());
    }

    @Test
    void settingsDoNotShowTheirSecret() {
        assertNoPieceOfTheKey(new AgentProperties.Intake(KEY, null).toString());
    }

    private static AnthropicModel modelWith(String credential, String value) {
        if (credential.equals("x-api-key")) { // a header of one's own, as ANTHROPIC_CUSTOM_HEADERS can set it
            var client = AnthropicOkHttpClient.builder().putHeader(credential, value).logLevel(LogLevel.OFF)
                    .baseUrl(System.getProperty("anthropic.baseUrl")).maxRetries(0).build();
            return new AnthropicModel(client, JsonMapper.shared(), "claude-haiku-5-5");
        }
        System.setProperty(credential, value);
        return AnthropicModel.fromEnv("claude-haiku-5-5", Duration.ofSeconds(5), JsonMapper.shared());
    }

    private static ModelException failure(AnthropicModel model) {
        Throwable failure = catchThrowable(() -> model.complete(REQUEST,
                new CallOptions(Role.LEAD, "test", false, null, 8192)));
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
