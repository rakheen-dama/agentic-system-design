package com.agenticsystemdesign.llmfundamentals.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The opt-in Anthropic adapter, driven through the real SDK against a local stub of the Messages API's
 * streaming format. No API key, no network: it catches an SDK or Jackson incompatibility in `./gradlew build`.
 */
class AnthropicModelTest {

    private final JsonMapper json = JsonMapper.builder().build();
    private final AtomicReference<String> lastBody = new AtomicReference<>();
    private HttpServer server;

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    private AnthropicModel serve(int status, String contentType, String body) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/messages", exchange -> {
            lastBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", contentType);
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
        var client = AnthropicOkHttpClient.builder().baseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                .apiKey("test-key-not-real").maxRetries(0).build();
        return new AnthropicModel(client, json, "claude-haiku-5-5", 1_000_000);
    }

    private static String sse(String type, String data) {
        return "event: " + type + "\ndata: " + data + "\n\n";
    }

    private static final String STREAM = sse("message_start", """
            {"type":"message_start","message":{"id":"msg_1","type":"message","role":"assistant",\
            "model":"claude-haiku-5-5","content":[],"stop_reason":null,"stop_sequence":null,\
            "usage":{"input_tokens":20,"output_tokens":1,"cache_read_input_tokens":900,\
            "cache_creation_input_tokens":0}}}""")
            + sse("content_block_start", """
            {"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""")
            + sse("content_block_delta", """
            {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"{\\"city\\":"}}""")
            + sse("content_block_delta", """
            {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"\\"Lyon\\"}"}}""")
            + sse("content_block_stop", """
            {"type":"content_block_stop","index":0}""")
            + sse("message_delta", """
            {"type":"message_delta","delta":{"stop_reason":"end_turn","stop_sequence":null},\
            "usage":{"output_tokens":7}}""")
            + sse("message_stop", """
            {"type":"message_stop"}""");

    @Test
    void readsTheStreamAndReportsCacheReadsAsCachedInput() throws IOException {
        AnthropicModel model = serve(200, "text/event-stream", STREAM);

        ModelResponse r = model.complete(ModelRequest.of("r", "t",
                        List.of(Message.system("long stable prefix"), Message.user("Lyon?"))),
                ModelAdapter.StreamListener.NONE);

        assertThat(r.content()).isEqualTo("{\"city\":\"Lyon\"}");
        assertThat(r.usage().inputTokens()).as("uncached + cache reads").isEqualTo(920);
        assertThat(r.usage().cachedInputTokens()).isEqualTo(900);
        assertThat(r.usage().outputTokens()).isEqualTo(7);
        assertThat(r.finishReason()).isEqualTo(ModelResponse.FinishReason.STOP);
        assertThat(r.timings().firstContentMs()).isNotNegative();
    }

    @Test
    void sendsTheCacheBreakpointTheSchemaAndThinkingOff() throws IOException {
        AnthropicModel model = serve(200, "text/event-stream", STREAM);

        model.complete(ModelRequest.of("r", "t", List.of(Message.system("prefix"), Message.user("q")))
                        .withSchema(json.readTree("{\"type\":\"object\",\"additionalProperties\":false}"))
                        .withMaxOutputTokens(300),
                ModelAdapter.StreamListener.NONE);

        JsonNode sent = json.readTree(lastBody.get());
        assertThat(sent.path("model").asString()).isEqualTo("claude-haiku-5-5");
        assertThat(sent.path("max_tokens").asInt()).isEqualTo(300);
        assertThat(sent.path("system").get(0).path("cache_control").path("type").asString()).isEqualTo("ephemeral");
        assertThat(sent.path("thinking").path("type").asString()).isEqualTo("disabled");
        assertThat(sent.path("output_config").path("format").path("schema").path("type").asString())
                .isEqualTo("object");
        assertThat(sent.has("temperature")).as("Haiku 5.5 rejects non-default sampling").isFalse();
    }

    @Test
    void claudeEstimatesUseItsOwnDenserRatio() throws IOException {
        AnthropicModel model = serve(200, "text/event-stream", STREAM);

        assertThat(model.charsPerToken()).isLessThan(com.agenticsystemdesign.llmfundamentals.tokens.TokenEstimator
                .DEFAULT_CHARS_PER_TOKEN);
    }

    @Test
    void anOverloadedErrorInTheMiddleOfTheStreamIsRetryable() throws IOException {
        // CodeRabbit: an SSE error event arrives with the stream's status, 200, and was classed as not retryable.
        AnthropicModel model = serve(200, "text/event-stream", sse("message_start", """
                {"type":"message_start","message":{"id":"msg_1","type":"message","role":"assistant",\
                "model":"claude-haiku-5-5","content":[],"stop_reason":null,"stop_sequence":null,\
                "usage":{"input_tokens":20,"output_tokens":1}}}""") + sse("error", """
                {"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}"""));

        assertThatThrownBy(() -> model.complete(ModelRequest.of("r", "t", List.of(Message.user("q"))),
                ModelAdapter.StreamListener.NONE))
                .isInstanceOfSatisfying(ModelException.class, e -> assertThat(e.retryable()).isTrue());
    }

    @Test
    void aRateLimitIsRetryable() throws IOException {
        AnthropicModel model = serve(429, "application/json", """
                {"type":"error","error":{"type":"rate_limit_error","message":"slow down"}}""");

        assertThatThrownBy(() -> model.complete(ModelRequest.of("r", "t", List.of(Message.user("q"))),
                ModelAdapter.StreamListener.NONE))
                .isInstanceOfSatisfying(ModelException.class, e -> {
                    assertThat(e.status()).isEqualTo(429);
                    assertThat(e.retryable()).isTrue();
                });
    }
}
