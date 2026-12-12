package com.agenticsystemdesign.contextengineering.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.models.beta.AnthropicBeta;
import com.anthropic.models.beta.messages.MessageCreateParams;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The adapters' wire formats for tools, without a real model: a stub Ollama, and Anthropic's request builder. */
class AdapterWireFormatTest {

    static final JsonMapper JSON = JsonMapper.builder().build();
    static final ToolDefinition LOOKUP = new ToolDefinition("lookup_order", "Look up an order.", JSON.readTree(
            "{\"type\":\"object\",\"properties\":{\"order_id\":{\"type\":\"string\"}},\"required\":[\"order_id\"]}"));
    static final ToolCall CALL = new ToolCall("call_1", "lookup_order", JSON.readTree("{\"order_id\":\"A2207\"}"),
            "{\"order_id\":\"A2207\"}");
    static final List<Message> CONVERSATION = List.of(Message.system("You help."), Message.user("Return A2207?"),
            Message.assistant("", List.of(CALL)), Message.toolResult(CALL, "Delivered 41 days ago."));

    @Test
    void ollamaSendsToolsAndToolResultsAndReadsToolCalls() throws IOException {
        AtomicReference<JsonNode> sent = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/chat", exchange -> {
            sent.set(JSON.readTree(exchange.getRequestBody().readAllBytes()));
            byte[] body = """
                    {"message":{"role":"assistant","content":"","tool_calls":[
                      {"function":{"name":"lookup_order","arguments":{"order_id":"A2207"}}}]},
                     "done":true,"done_reason":"stop","prompt_eval_count":120,"prompt_eval_cached_count":100,
                     "eval_count":12,"prompt_eval_duration":5000000,"eval_duration":9000000}"""
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            var model = new OllamaModel(RestClient.builder(), JSON, "http://127.0.0.1:" + server.getAddress().getPort(),
                    "qwen3.5:4b", 8192, Duration.ofSeconds(2), Duration.ofSeconds(5));
            var r = model.complete(ModelRequest.of("r", "t", CONVERSATION).withTools(List.of(LOOKUP)));

            JsonNode body = sent.get();
            assertThat(body.path("tools").get(0).path("function").path("name").asString()).isEqualTo("lookup_order");
            JsonNode messages = body.path("messages");
            assertThat(messages.get(2).path("tool_calls").get(0).path("function").path("arguments").path("order_id")
                    .asString()).isEqualTo("A2207");
            assertThat(messages.get(3).path("role").asString()).isEqualTo("tool");
            assertThat(messages.get(3).path("tool_name").asString()).isEqualTo("lookup_order");

            assertThat(r.toolCalls()).singleElement().satisfies(c -> {
                assertThat(c.name()).isEqualTo("lookup_order");
                assertThat(c.id()).startsWith("call_"); // Ollama gives none; the adapter makes one
                assertThat(c.arguments().path("order_id").asString()).isEqualTo("A2207");
            });
            assertThat(r.finishReason()).isEqualTo(ModelResponse.FinishReason.TOOL_CALLS);
            assertThat(r.usage().cachedInputTokens()).isEqualTo(100);
            assertThat(r.timings().prefillMs()).isEqualTo(5);
        } finally {
            server.stop(0);
        }
    }

    /** PR review: a 200 whose body isn't JSON is a retryable model failure, not an unhandled exception. */
    @Test
    void anUnreadableOllamaResponseIsARetryableModelFailure() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/chat", exchange -> {
            byte[] body = "{\"message\":{\"role\":\"assist".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            var model = new OllamaModel(RestClient.builder(), JSON, "http://127.0.0.1:" + server.getAddress().getPort(),
                    "qwen3.5:4b", 8192, Duration.ofSeconds(2), Duration.ofSeconds(5));
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> model.complete(ModelRequest.of("r", "t", CONVERSATION)))
                    .isInstanceOfSatisfying(ModelException.class, e -> {
                        assertThat(e.retryable()).isTrue();
                        assertThat(e.maybeBilled()).isTrue();
                    });
        } finally {
            server.stop(0);
        }
    }

    @Test
    void anthropicPairsToolUseWithToolResultAndAddsTheCompactionHeaderWhenABlockIsCarried() {
        var model = new AnthropicModel(AnthropicOkHttpClient.builder().apiKey("test").build(), JSON,
                "claude-haiku-5-5", 8192);
        MessageCreateParams params = model.params(ModelRequest.of("r", "t", CONVERSATION).withTools(List.of(LOOKUP)))
                .build();
        assertThat(params.system()).isPresent();
        var messages = params.messages();
        assertThat(messages).hasSize(3); // user, assistant (tool_use), user (tool_result)
        assertThat(messages.get(1).toString()).contains("tool_use", "call_1", "A2207");
        assertThat(messages.get(2).toString()).contains("tool_result", "call_1");
        assertThat(params.tools()).isPresent();
        assertThat(params.betas().orElse(List.of())).doesNotContain(AnthropicBeta.COMPACT_2026_09_04);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> model.params(ModelRequest.of("r", "handoff",
                CONVERSATION)).build()).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("defines no tools");

        // Found on the first Claude run: every object in a structured-output schema needs additionalProperties false.
        JsonNode nested = JSON.readTree("{\"type\":\"object\",\"properties\":{\"conditions\":{\"type\":\"array\","
                + "\"items\":{\"type\":\"object\",\"properties\":{\"source\":{\"type\":\"string\"}}}}}}");
        JsonNode closed = AnthropicModel.closed(nested.deepCopy());
        assertThat(closed.path("additionalProperties").asBoolean(true)).isFalse();
        assertThat(closed.at("/properties/conditions/items/additionalProperties").asBoolean(true)).isFalse();
        assertThat(nested.has("additionalProperties")).isFalse(); // the caller's schema is left alone

        List<Message> compacted = List.of(Message.system("You help."),
                Message.compaction(new CompactionBlock("Summary.", "sig")), Message.user("Next?"));
        MessageCreateParams withBlock = model.params(ModelRequest.of("r", "t", compacted)).build();
        assertThat(withBlock.betas().orElse(List.of())).contains(AnthropicBeta.COMPACT_2026_09_04);
        assertThat(withBlock.messages().getFirst().toString()).contains("compaction", "sig");
    }
}
