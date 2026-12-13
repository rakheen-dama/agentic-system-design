package com.agenticsystemdesign.agentsandharnesses.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.contracts.ChatMessage;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelAdapter;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelCallException;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelCallException.Kind;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelReply;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolCall;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolDefinition;
import com.agenticsystemdesign.agentsandharnesses.contracts.Trace;
import com.agenticsystemdesign.agentsandharnesses.contracts.TraceEvent;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Hardening, not the lesson: what the Ollama and Anthropic adapters put on the wire, against stub servers. */
class AdapterWireHardeningTest {

    private static final JsonMapper JSON = JsonMapper.shared();

    private record Canned(int status, String retryAfter, String body, boolean hang) {
        static Canned ok(String body) {
            return new Canned(200, null, body, false);
        }
    }

    private final List<String> received = new CopyOnWriteArrayList<>();
    private final CountDownLatch released = new CountDownLatch(1);
    private HttpServer server;

    @AfterEach
    void stop() {
        released.countDown();
        if (server != null) {
            server.stop(0);
        }
    }

    /** A server that answers each request on {@code path} with the next canned reply; returns its base URL. */
    private String serve(String path, Canned... replies) throws IOException {
        Deque<Canned> queue = new ArrayDeque<>(List.of(replies));
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
        server.createContext(path, exchange -> {
            received.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            Canned reply;
            synchronized (queue) {
                reply = queue.size() > 1 ? queue.removeFirst() : queue.getFirst();
            }
            if (reply.hang()) {
                try {
                    released.await(30, TimeUnit.SECONDS); // a model that never answers
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            byte[] bytes = reply.body().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            if (reply.retryAfter() != null) {
                exchange.getResponseHeaders().add("Retry-After", reply.retryAfter());
            }
            exchange.sendResponseHeaders(reply.status(), bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private static OllamaModel ollama(String baseUrl) {
        return new OllamaModel(baseUrl, "qwen3.5:4b", 8192, false, Duration.ofSeconds(2), Duration.ofSeconds(30));
    }

    private static AnthropicModel anthropic(String baseUrl) {
        return new AnthropicModel(AnthropicOkHttpClient.builder().baseUrl(baseUrl).apiKey("test-key-not-real")
                .maxRetries(0).build(), "claude-haiku-5-5", 8192);
    }

    private static ModelRequest ask(List<ChatMessage> messages, List<ToolDefinition> tools) {
        return new ModelRequest("run-1", false, messages, tools, 256, 2);
    }

    private static final List<ChatMessage> TASK = List.of(ChatMessage.system("You fix bugs in the shop."),
            ChatMessage.user("ISSUE-101: the total goes negative."));

    private static List<ChatMessage> afterCall(ToolCall call) {
        return List.of(TASK.get(0), TASK.get(1), ChatMessage.assistant("", List.of(call)),
                ChatMessage.toolResult(call.id(), "no such file"));
    }

    private static final String OLLAMA_TOOL_CALL = """
            {"model":"qwen3.5:4b","message":{"role":"assistant","content":"","thinking":"private reasoning",
             "tool_calls":[{"function":{"name":"read_file","arguments":{"path":null,"line":3}}}]},
             "done":true,"done_reason":"stop","prompt_eval_count":120,"prompt_eval_cached_count":100,"eval_count":12}""";

    private static final String CLAUDE_TOOL_USE = """
            {"id":"msg_1","type":"message","role":"assistant","model":"claude-haiku-5-5",
             "content":[{"type":"text","text":"Reading it."},
                        {"type":"tool_use","id":"toolu_1","name":"read_file","input":{"path":null}}],
             "stop_reason":"tool_use","stop_sequence":null,
             "usage":{"input_tokens":20,"output_tokens":9,"cache_read_input_tokens":900,
                      "cache_creation_input_tokens":100}}""";

    @Test
    void aJsonNullArgumentStaysNull() throws IOException {
        // Ollama: a null argument comes back as null (not dropped, not "null"), and goes out again as null.
        OllamaModel ollama = ollama(serve("/api/chat", Canned.ok(OLLAMA_TOOL_CALL)));
        ModelReply reply = ollama.complete(ask(TASK, List.of()));

        assertThat(reply.text()).as("reasoning never reaches text").isEmpty();
        assertThat(reply.usage().inputTokens()).isEqualTo(120);
        assertThat(reply.usage().cachedInputTokens()).isEqualTo(100);
        assertThat(reply.toolCalls().getFirst().id()).as("the gateway assigns it").isNull();
        JsonNode arguments = JSON.readTree(reply.toolCalls().getFirst().argumentsJson());
        assertThat(arguments.has("path")).isTrue();
        assertThat(arguments.get("path").isNull()).isTrue();

        var call = new ToolCall("call_1_1", "read_file", reply.toolCalls().getFirst().argumentsJson());
        ollama.complete(ask(afterCall(call), List.of()));
        JsonNode sent = JSON.readTree(received.getLast()).path("messages");
        JsonNode sentArguments = sent.get(2).path("tool_calls").get(0).path("function").path("arguments");
        assertThat(sentArguments.has("path")).isTrue();
        assertThat(sentArguments.get("path").isNull()).isTrue();
        assertThat(sent.get(3).path("tool_name").asString()).isEqualTo("read_file");
        server.stop(0);

        // Claude: the same, through the SDK's own Jackson.
        received.clear();
        AnthropicModel claude = anthropic(serve("/v1/messages", Canned.ok(CLAUDE_TOOL_USE)));
        ModelReply claudeReply = claude.complete(ask(TASK, List.of()));

        assertThat(claudeReply.toolCalls().getFirst().id()).isEqualTo("toolu_1");
        assertThat(JSON.readTree(claudeReply.toolCalls().getFirst().argumentsJson()).get("path").isNull()).isTrue();
        assertThat(claudeReply.usage().inputTokens()).as("uncached + cache reads + cache writes").isEqualTo(1020);
        assertThat(claudeReply.usage().cachedInputTokens()).isEqualTo(900);

        claude.complete(ask(afterCall(claudeReply.toolCalls().getFirst()), List.of()));
        JsonNode input = JSON.readTree(received.getLast()).path("messages").get(1).path("content").get(0).path("input");
        assertThat(input.has("path")).isTrue();
        assertThat(input.get("path").isNull()).isTrue();
    }

    @Test
    void theAnthropicAdapterSendsStrictSchemas() throws IOException {
        AnthropicModel claude = anthropic(serve("/v1/messages", Canned.ok(CLAUDE_TOOL_USE)));
        var editFile = new ToolDefinition("edit_file", "Replace text in a file.", """
                {"type":"object","properties":{
                   "path":{"type":"string"},
                   "edit":{"type":"object","properties":{"old":{"type":"string"},"new":{"type":"string"}}},
                   "more":{"type":"array","items":{"type":"object","properties":{"line":{"type":"integer"}}}}},
                 "required":["path","edit"]}""");

        var call = new ToolCall("toolu_1", "edit_file", "{\"path\":\"a\"}");
        claude.complete(ask(List.of(TASK.get(0), TASK.get(1), ChatMessage.assistant("", List.of(call)),
                ChatMessage.user("Harness: 1 minute left."), ChatMessage.toolResult("toolu_1", "edited")),
                List.of(editFile)));

        JsonNode sent = JSON.readTree(received.getLast());
        JsonNode tool = sent.path("tools").get(0);
        assertThat(tool.path("strict").asBoolean()).isTrue();
        JsonNode schema = tool.path("input_schema");
        assertThat(schema.path("additionalProperties").isBoolean()).isTrue();
        assertThat(schema.path("additionalProperties").asBoolean()).isFalse();
        assertThat(schema.at("/properties/edit/additionalProperties").asBoolean(true)).isFalse();
        assertThat(schema.at("/properties/more/items/additionalProperties").asBoolean(true)).isFalse();
        assertThat(schema.at("/properties/path").has("additionalProperties")).as("not an object").isFalse();
        assertThat(schema.path("required").toString()).isEqualTo("[\"path\",\"edit\"]");

        // The cache breakpoint sits after the stable prefix (system + task: stablePrefixMessages = 2), on the task.
        assertThat(sent.path("system").get(0).has("cache_control")).isFalse();
        JsonNode messages = sent.path("messages");
        assertThat(messages.get(0).path("content").get(0).path("cache_control").path("type").asString())
                .isEqualTo("ephemeral");
        assertThat(messages.get(1).path("content").get(0).has("cache_control")).isFalse();
        assertThat(messages.get(2).path("content").get(0).path("type").asString()).isEqualTo("tool_result");
        assertThat(messages.get(2).path("content").get(0).has("cache_control")).isFalse();
        assertThat(messages.get(2).path("content").get(1).path("text").asString())
                .as("a note goes after the tool_result, never before it").isEqualTo("Harness: 1 minute left.");
        assertThat(sent.path("thinking").path("type").asString()).isEqualTo("disabled");
        assertThat(sent.path("max_tokens").asInt()).isEqualTo(256);
    }

    @Test
    void anInterruptedOllamaCallStopsAtOnce() throws Exception {
        OllamaModel ollama = ollama(serve("/api/chat", new Canned(200, null, OLLAMA_TOOL_CALL, true)));
        var failure = new AtomicReference<Throwable>();
        var stillInterrupted = new AtomicReference<Boolean>();
        // A platform thread, like the activity executor's: on a virtual thread even a blocking socket read is
        // interruptible, which would hide a request factory that ignores interrupts.
        Thread call = Thread.ofPlatform().start(() -> {
            try {
                ollama.complete(ask(TASK, List.of()));
            } catch (Throwable t) {
                failure.set(t);
                stillInterrupted.set(Thread.currentThread().isInterrupted());
            }
        });
        try {
            long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            while (received.isEmpty() && call.isAlive() && System.nanoTime() < deadline) {
                Thread.sleep(10); // until the request has reached the "model"
            }
            assertThat(received).as("the request reached the model (worker failure: %s)", failure.get()).isNotEmpty();

            long start = System.nanoTime();
            call.interrupt();
            call.join(Duration.ofSeconds(2));

            assertThat(call.isAlive()).as("the call returned without waiting for the model").isFalse();
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(1));
        } finally {
            call.interrupt();
            call.join(Duration.ofSeconds(10));
        }
        assertThat(failure.get()).isInstanceOf(ModelCallException.class);
        assertThat(((ModelCallException) failure.get()).costsNothing()).as("never retried in-process").isFalse();
        assertThat(stillInterrupted.get()).as("the interrupt is kept for the activity").isTrue();
    }

    @Test
    void providerErrorsSayWhetherTheyCostNothing() throws IOException {
        String error = "{\"type\":\"error\",\"error\":{\"type\":\"overloaded_error\",\"message\":\"busy\"}}";
        OllamaModel ollama = ollama(serve("/api/chat", new Canned(429, "2", "{\"error\":\"slow down\"}", false),
                new Canned(503, null, "{\"error\":\"server busy\"}", false),
                new Canned(500, null, "{\"error\":\"runner crashed\"}", false),
                new Canned(404, null, "{\"error\":\"model not found\"}", false),
                new Canned(200, null, "", false)));

        ModelCallException limited = failure(ollama);
        assertThat(limited.kind()).isEqualTo(Kind.RATE_LIMITED);
        assertThat(limited.retryAfterMillis()).isEqualTo(2000);
        assertThat(failure(ollama).kind()).isEqualTo(Kind.OVERLOADED);
        assertThat(failure(ollama).kind()).isEqualTo(Kind.SERVER_ERROR);
        assertThat(failure(ollama).kind()).isEqualTo(Kind.BAD_REQUEST);
        assertThat(failure(ollama).kind()).as("an empty 200 is not a free reply").isEqualTo(Kind.SERVER_ERROR);
        server.stop(0);

        AnthropicModel claude = anthropic(serve("/v1/messages", new Canned(529, null, error, false),
                new Canned(429, "3", error.replace("overloaded_error", "rate_limit_error"), false)));
        assertThat(failure(claude).kind()).isEqualTo(Kind.OVERLOADED);
        ModelCallException claudeLimited = failure(claude);
        assertThat(claudeLimited.kind()).isEqualTo(Kind.RATE_LIMITED);
        assertThat(claudeLimited.retryAfterMillis()).isEqualTo(3000);

        int closedPort;
        try (var socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        assertThat(failure(ollama("http://127.0.0.1:" + closedPort)).kind()).as("connection refused")
                .isEqualTo(Kind.UNREACHABLE);
    }

    /**
     * Seen live (WP8c, Ollama 0.40.22): qwen3.5:4b wrote a tool call its XML parser couldn't read, and Ollama answered
     * 500 with the parser's error and no reply. Three in a row ended a suite run as MODEL_FAILED. That 500 is a failed
     * call the model can fix, not a server error; any other 500 still is one. Through the real gateway it is one try,
     * logged and charged at its worst case like any failure that may have been billed, never retried in-process.
     */
    @Test
    void anOllamaToolCallItCouldNotParseIsAMistakeTheModelCanFixNotAServerError() throws IOException {
        String garbled = "{\"error\":\"XML syntax error on line 3: element \\u003cfunction\\u003e closed by "
                + "\\u003c/parameter\\u003e\"}";
        OllamaModel ollama = ollama(serve("/api/chat", new Canned(500, null, garbled, false),
                new Canned(500, null, "{\"error\":\"error parsing tool call: raw='{\\\"path\\\":', err=unexpected "
                        + "end of JSON input\"}", false),
                new Canned(500, null, "{\"error\":\"model runner crashed: XML syntax error\"}", false),
                new Canned(500, null, garbled, false)));

        ModelCallException unparsed = failure(ollama);
        assertThat(unparsed.kind()).isEqualTo(Kind.MALFORMED_TOOL_CALL);
        assertThat(unparsed.getMessage()).endsWith("(XML syntax error on line 3: element <function> closed by "
                + "</parameter>)");
        assertThat(unparsed.costsNothing()).as("generation ran: it may have been billed").isFalse();
        assertThat(failure(ollama).kind()).as("the template parser's error").isEqualTo(Kind.MALFORMED_TOOL_CALL);
        assertThat(failure(ollama).kind()).as("only the parser's own error").isEqualTo(Kind.SERVER_ERROR);

        List<TraceEvent> rows = new CopyOnWriteArrayList<>();
        var prices = new PriceTable(Map.of("qwen3.5:4b", new AgentProperties.Price(1.0, 1.0, 0.1, 1.0, "test")));
        var gateway = new MeteredModelGateway(ollama, prices, new TokenEstimator(), new Trace() {
            public void record(TraceEvent event) { rows.add(event); }
            public List<TraceEvent> events(String runId) { return List.copyOf(rows); }
        }, new AgentProperties.Retry(3, Duration.ofMillis(1), Duration.ofMillis(10)));
        ModelGateway.Attempt attempt = gateway.reserve(ask(TASK, List.of()), 1.0);
        assertThat(catchThrowableOfType(ModelCallException.class, () -> attempt.call(4, 1)).kind())
                .isEqualTo(Kind.MALFORMED_TOOL_CALL);
        assertThat(rows).extracting(TraceEvent::status).containsExactly(CallLog.FAILED);
        assertThat(attempt.chargedUsd()).isEqualTo(rows.getFirst().costUsd()).isPositive();
    }

    private static ModelCallException failure(ModelAdapter adapter) {
        return catchThrowableOfType(ModelCallException.class, () -> adapter.complete(ask(TASK, List.of())));
    }
}
