package com.agenticsystemdesign.llmfundamentals.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.llmfundamentals.gateway.ModelAdapter.DeltaKind;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelResponse.FinishReason;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The Ollama adapter against a stub server that replays Ollama's streaming format (one JSON object per line),
 * shaped like what Ollama 0.40 returned for qwen3.5:4b. No model needed.
 */
class OllamaModelTest {

    private final JsonMapper json = JsonMapper.builder().build();
    private HttpServer server;
    private final AtomicReference<String> lastBody = new AtomicReference<>();

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    private OllamaModel serve(int status, String... lines) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/chat", exchange -> {
            lastBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] body = String.join("\n", lines).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        return new OllamaModel(RestClient.builder(), json, "http://127.0.0.1:" + server.getAddress().getPort(),
                "qwen3.5:4b", 8192, Duration.ofSeconds(2), Duration.ofSeconds(5), Duration.ofSeconds(30));
    }

    private static String lp(String token) {
        return "{\"token\":\"" + token + "\",\"logprob\":-0.01,\"top_logprobs\":[{\"token\":\"" + token
                + "\",\"logprob\":-0.01},{\"token\":\"x\",\"logprob\":-4.6}]}";
    }

    private static String chunk(String thinking, String content, String token) {
        return "{\"message\":{\"role\":\"assistant\",\"content\":\"" + content + "\",\"thinking\":\"" + thinking
                + "\"},\"done\":false,\"logprobs\":[" + lp(token) + "]}";
    }

    @Test
    void separatesReasoningFromTheAnswerAndReadsUsageAndTimings() throws IOException {
        OllamaModel model = serve(200,
                chunk("Two", "", "Two"),
                chunk(" plus two", "", " plus two"),
                chunk("", "4", "4"),
                "{\"message\":{\"role\":\"assistant\",\"content\":\"\"},\"done\":true,\"done_reason\":\"stop\","
                        + "\"prompt_eval_count\":12,\"prompt_eval_cached_count\":8,\"eval_count\":5,\"load_duration\":3000000,"
                        + "\"prompt_eval_duration\":40000000,\"eval_duration\":90000000}");
        List<String> deltas = new ArrayList<>();

        ModelResponse r = model.complete(
                ModelRequest.of("r", "t", List.of(Message.user("2+2?"))).withThink(true).withTopLogprobs(2),
                (kind, text) -> deltas.add(kind + ":" + text));

        assertThat(r.content()).isEqualTo("4");
        assertThat(r.reasoning()).isEqualTo("Two plus two");
        assertThat(r.usage().inputTokens()).isEqualTo(12);
        assertThat(r.usage().outputTokens()).isEqualTo(5);
        assertThat(r.usage().cachedInputTokens()).isEqualTo(8);
        assertThat(r.usage().reasoningTokens()).as("everything generated except the one answer token").isEqualTo(4);
        assertThat(r.timings().prefillMs()).isEqualTo(40);
        assertThat(r.timings().decodeMs()).isEqualTo(90);
        assertThat(r.timings().firstContentMs()).isGreaterThanOrEqualTo(r.timings().firstTokenMs());
        assertThat(r.logprobs()).as("answer tokens only").singleElement()
                .satisfies(t -> assertThat(t.top()).hasSize(2));
        assertThat(deltas).containsExactly(DeltaKind.REASONING + ":Two", DeltaKind.REASONING + ": plus two",
                DeltaKind.CONTENT + ":4");
        assertThat(r.finishReason()).isEqualTo(FinishReason.STOP);
    }

    @Test
    void namesTheCaseWhereReasoningUsedTheWholeLengthLimit() throws IOException {
        OllamaModel model = serve(200,
                chunk("Let me think", "", "Let"),
                "{\"message\":{\"role\":\"assistant\",\"content\":\"\"},\"done\":true,\"done_reason\":\"length\","
                        + "\"prompt_eval_count\":30,\"eval_count\":400}");

        ModelResponse r = model.complete(ModelRequest.of("r", "t", List.of(Message.user("q"))).withThink(true),
                ModelAdapter.StreamListener.NONE);

        assertThat(r.finishReason()).isEqualTo(FinishReason.REASONING_TRUNCATED);
        assertThat(r.content()).isEmpty();
    }

    @Test
    void sendsSchemaSamplingAndTheContextSize() throws IOException {
        OllamaModel model = serve(200,
                "{\"message\":{\"content\":\"{}\"},\"done\":true,\"done_reason\":\"stop\"}");
        JsonNode schema = json.readTree("{\"type\":\"object\"}");

        model.complete(ModelRequest.of("r", "t", List.of(Message.system("s"), Message.user("u")))
                        .withSchema(schema).withSampling(ModelRequest.Sampling.greedy()).withMaxOutputTokens(77),
                ModelAdapter.StreamListener.NONE);

        JsonNode sent = json.readTree(lastBody.get());
        assertThat(sent.path("format").path("type").asString()).isEqualTo("object");
        assertThat(sent.path("options").path("temperature").asDouble()).isZero();
        assertThat(sent.path("options").path("num_ctx").asInt()).isEqualTo(8192);
        assertThat(sent.path("options").path("num_predict").asInt()).isEqualTo(77);
        assertThat(sent.path("messages").get(0).path("role").asString()).isEqualTo("system");
        assertThat(sent.path("stream").asBoolean()).isTrue();
    }

    @Test
    void serverErrorsAreRetryableAndBadRequestsAreNot() throws IOException {
        assertThatThrownBy(() -> serve(503, "{\"error\":\"busy\"}").complete(
                ModelRequest.of("r", "t", List.of(Message.user("q"))), ModelAdapter.StreamListener.NONE))
                .isInstanceOfSatisfying(ModelException.class, e -> assertThat(e.retryable()).isTrue());
        stop();
        assertThatThrownBy(() -> serve(400, "{\"error\":\"bad\"}").complete(
                ModelRequest.of("r", "t", List.of(Message.user("q"))), ModelAdapter.StreamListener.NONE))
                .isInstanceOfSatisfying(ModelException.class, e -> assertThat(e.retryable()).isFalse());
    }

    @Test
    void aStreamThatGoesQuietIsCutOffByTheIdleTimeout() throws IOException {
        // A stream that stalls after its headers fails after the idle timeout, well before the whole-call deadline.
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/chat", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.sendResponseHeaders(200, 0); // chunked
            OutputStream out = exchange.getResponseBody();
            out.write((chunk("", "Yes", "Yes") + "\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
            try {
                Thread.sleep(4_000); // the model "goes quiet"
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            out.close();
        });
        server.start();
        OllamaModel model = new OllamaModel(RestClient.builder(), json,
                "http://127.0.0.1:" + server.getAddress().getPort(), "qwen3.5:4b", 8192, Duration.ofSeconds(1),
                Duration.ofSeconds(1), Duration.ofSeconds(30));
        long start = System.nanoTime();

        assertThatThrownBy(() -> model.complete(ModelRequest.of("r", "t", List.of(Message.user("q"))),
                ModelAdapter.StreamListener.NONE))
                .isInstanceOfSatisfying(ModelException.class, e -> {
                    assertThat(e.getMessage()).contains("went quiet");
                    assertThat(e.retryable()).isTrue();
                });
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(3));
    }

    @Test
    void aHealthyStreamMayRunLongerThanTheTimeoutAsLongAsItKeepsTalking() throws IOException {
        // Review question (CodeRabbit): is the JDK client's timeout per read, or one deadline for the whole response?
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/chat", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.sendResponseHeaders(200, 0);
            OutputStream out = exchange.getResponseBody();
            for (int i = 0; i < 10; i++) { // a token every 300 ms for 3 s: never quiet for 1 s
                out.write((chunk("", "x", "x") + "\n").getBytes(StandardCharsets.UTF_8));
                out.flush();
                try {
                    Thread.sleep(300);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }
            out.write("{\"message\":{\"content\":\"\"},\"done\":true,\"done_reason\":\"stop\"}\n"
                    .getBytes(StandardCharsets.UTF_8));
            out.close();
        });
        server.start();
        OllamaModel model = new OllamaModel(RestClient.builder(), json,
                "http://127.0.0.1:" + server.getAddress().getPort(), "qwen3.5:4b", 8192, Duration.ofSeconds(1),
                Duration.ofSeconds(1), Duration.ofSeconds(30));

        ModelResponse r = model.complete(ModelRequest.of("r", "t", List.of(Message.user("q"))),
                ModelAdapter.StreamListener.NONE);

        assertThat(r.content()).isEqualTo("xxxxxxxxxx");
    }

    @Test
    void anUnreachableServerIsARetryableNetworkFailure() {
        OllamaModel model = new OllamaModel(RestClient.builder(), json, "http://127.0.0.1:1", "m", 8192,
                Duration.ofMillis(200), Duration.ofMillis(200), Duration.ofSeconds(5));

        assertThatThrownBy(() -> model.complete(ModelRequest.of("r", "t", List.of(Message.user("q"))),
                ModelAdapter.StreamListener.NONE))
                .isInstanceOfSatisfying(ModelException.class, e -> assertThat(e.retryable()).isTrue());
    }
}
