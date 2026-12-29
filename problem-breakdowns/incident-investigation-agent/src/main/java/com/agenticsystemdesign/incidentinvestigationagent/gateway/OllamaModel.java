package com.agenticsystemdesign.incidentinvestigationagent.gateway;

import com.agenticsystemdesign.incidentinvestigationagent.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ModelResponse.Usage;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A local model through Ollama's REST API ({@code POST /api/chat}, {@code stream: true}), with tools. The reply comes
 * as one JSON object per line: text and thinking pieces, tool calls when complete, and the token counts on the last
 * line. {@code response-timeout} is an idle limit, not a deadline ({@link Watchdog}): a long generation that keeps
 * sending lines is never cut off, a stalled one ends the call. {@code num_ctx} is the role's context window,
 * kept modest (CLAUDE.md "Memory"; roles sharing a local model should share a window, or Ollama reloads it);
 * {@code think} follows the role.
 *
 * <p>Ollama gives tool calls no id, so this adapter makes one to pair each result with its call. A tool call so
 * garbled that Ollama's parser can't read it comes back as an error (a 500, or an error line mid-stream) with the
 * parser's message: that is {@link ModelException#malformedToolCall}, a mistake the model can fix.
 */
public class OllamaModel implements ModelAdapter {

    private static final List<String> TOOL_CALL_PARSE_ERRORS = List.of("XML syntax error", "error parsing tool call");

    private final RestClient http;
    private final JsonMapper json;
    private final String baseUrl;
    private final String model;
    private final Duration idleLimit;

    public OllamaModel(RestClient.Builder builder, JsonMapper json, String baseUrl, String model,
                       Duration connectTimeout, Duration responseTimeout) {
        HttpClient client = HttpClient.newBuilder().connectTimeout(connectTimeout).build();
        // No read timeout on the factory: Spring's JDK client makes it a deadline for the whole reply.
        // No password: it is never sent, and errors quote the URL.
        this.baseUrl = baseUrl.replaceFirst("^(\\w+://)[^/?#]*@", "$1");
        if (this.baseUrl.contains("@")) { // a password with a / in it, or a path? Nobody can tell, so it isn't quoted
            throw new IllegalArgumentException("Ollama's URL has an @ behind its host, or no http:// in front. "
                    + "Leave out a user name and password: they are never sent.");
        }
        this.http = builder.baseUrl(this.baseUrl).requestFactory(new JdkClientHttpRequestFactory(client)).build();
        this.json = json;
        this.model = model;
        this.idleLimit = responseTimeout;
    }

    @Override
    public ModelResponse complete(ModelRequest request, CallOptions options) {
        Map<String, Object> body = chatBody(request, options);
        long start = System.nanoTime();
        Watchdog idle = new Watchdog(idleLimit);
        try {
            return http.post().uri("/api/chat").contentType(MediaType.APPLICATION_JSON).body(body)
                    .exchange((req, response) -> {
                        InputStream in = idle.watching(response.getBody());
                        if (response.getStatusCode().isError()) {
                            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                            throwIfToolCallParseError(errorOf(text));
                            throw ModelException.forStatus(response.getStatusCode().value(),
                                    "Ollama returned " + response.getStatusCode().value() + ": " + text);
                        }
                        try (var lines = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                            return read(lines, start, idle);
                        }
                    });
        } catch (RuntimeException e) {
            if (idle.fired()) {
                // It may have used the model (a prompt was being read, or tokens came before the stall).
                throw ModelException.network("Ollama sent nothing for " + idleLimit + " (the idle limit)", e);
            }
            if (e instanceof ResourceAccessException) {
                throw ModelException.network("Ollama is not reachable at " + baseUrl
                        + " (is `ollama serve` running?)", e);
            }
            if (e instanceof tools.jackson.core.JacksonException j) {
                // A line that isn't JSON (cut off mid-response): retryable, and it may have used the model.
                throw ModelException.network("Ollama's response could not be read: " + j.getOriginalMessage(), e);
            }
            throw e;
        } finally {
            idle.stop();
        }
    }

    private ModelResponse read(BufferedReader lines, long start, Watchdog idle) throws IOException {
        StringBuilder content = new StringBuilder();
        StringBuilder thinking = new StringBuilder();
        List<ToolCall> calls = new ArrayList<>();
        JsonNode last = null;
        String line;
        while ((line = lines.readLine()) != null) {
            idle.fed();
            if (line.isBlank()) {
                continue;
            }
            JsonNode chunk = json.readTree(line);
            if (chunk.has("error")) {
                String error = chunk.get("error").asString("");
                throwIfToolCallParseError(error);
                throw ModelException.forStatus(500, "Ollama error: " + error);
            }
            JsonNode msg = chunk.path("message");
            content.append(msg.path("content").asString(""));
            thinking.append(msg.path("thinking").asString(""));
            for (JsonNode c : msg.path("tool_calls")) {
                calls.add(toolCall(c));
            }
            if (chunk.path("done").asBoolean(false)) {
                last = chunk;
            }
        }
        if (last == null) {
            throw ModelException.network("Ollama's stream ended without a final line", null);
        }
        int input = last.path("prompt_eval_count").asInt(0);
        int cached = last.path("prompt_eval_cached_count").asInt(0);
        int output = last.path("eval_count").asInt(0);
        int reasoningTokens = thinking.isEmpty() ? 0 : Math.min(output, TokenEstimator.estimate(thinking.toString()));
        boolean hitLength = "length".equals(last.path("done_reason").asString(""));
        return new ModelResponse("ollama", model, content.toString(), thinking.toString(), calls,
                FinishReason.of(hitLength, !calls.isEmpty(), content.toString(), thinking.toString()),
                new Usage(input, output, cached, 0, reasoningTokens), elapsedMs(start), 0);
    }

    private static ToolCall toolCall(JsonNode c) {
        JsonNode fn = c.path("function");
        JsonNode args = fn.path("arguments");
        String id = c.path("id").asString("");
        if (id.isEmpty()) {
            id = "call_" + UUID.randomUUID().toString().substring(0, 8);
        }
        // Ollama parses the arguments; a string here means it couldn't, so keep the raw text for the error.
        return new ToolCall(id, fn.path("name").asString(""), args.isObject() ? args.toString() : args.asString(""));
    }

    Map<String, Object> chatBody(ModelRequest request, CallOptions call) {
        Map<String, Object> options = new LinkedHashMap<>();
        options.put("num_ctx", call.contextWindow());
        options.put("num_predict", request.maxOutputTokens());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("stream", true);
        body.put("think", call.think());
        body.put("messages", request.messages().stream().map(this::message).toList());
        if (!request.tools().isEmpty()) {
            body.put("tools", request.tools().stream().map(t -> Map.of("type", "function", "function",
                    Map.of("name", t.name(), "description", t.description(), "parameters", t.parameters()))).toList());
        }
        body.put("options", options);
        if (request.responseSchema() != null) {
            body.put("format", request.responseSchema()); // constrained decoding against this JSON schema
        }
        return body;
    }

    private Map<String, Object> message(Message m) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("role", m.kind().name().toLowerCase(Locale.ROOT));
        out.put("content", m.content());
        if (m.hasToolCalls()) {
            out.put("tool_calls", m.toolCalls().stream().map(c -> Map.of("type", "function", "function",
                    Map.of("name", c.name(), "arguments", c.argumentsObject().<Object>map(n -> n).orElse(Map.of()))))
                    .toList()); // a call the model garbled is replayed with empty arguments
        }
        if (m.kind() == Message.Kind.TOOL) {
            out.put("tool_name", m.toolName());
        }
        return out;
    }

    private String errorOf(String body) {
        try {
            return json.readTree(body).path("error").asString("");
        } catch (tools.jackson.core.JacksonException e) {
            return "";
        }
    }

    /**
     * Ollama couldn't parse the model's tool call: the model's mistake to fix. qwen3.5's parser reads XML tool calls
     * and fails with Go's {@code XML syntax error on line 3: ...} (seen live in agents-and-harnesses, Ollama 0.40).
     */
    private static void throwIfToolCallParseError(String error) {
        if (TOOL_CALL_PARSE_ERRORS.stream().anyMatch(error::startsWith)) {
            throw ModelException.malformedToolCall(error);
        }
    }

    /**
     * The idle limit of one call: fires when nothing arrived for {@code limit}, reset by every line. Before the reply
     * starts (Ollama sends its headers with the first token) it interrupts the caller, which cancels the request; once
     * the reply streams, it closes the stream, so the blocked read ends. {@link #stop()} runs on the caller's thread
     * and clears an interrupt the watchdog made.
     */
    static final class Watchdog {

        private final long limitNanos;
        private final Thread caller = Thread.currentThread();
        private final Thread patrol;
        private volatile long lastNanos = System.nanoTime();
        private InputStream stream;
        private boolean stopped;
        private boolean fired;
        private boolean interruptedCaller;

        Watchdog(Duration limit) {
            this.limitNanos = limit.toNanos();
            this.patrol = Thread.ofVirtual().start(this::patrol);
        }

        synchronized InputStream watching(InputStream body) {
            stream = body;
            fed();
            return body;
        }

        void fed() {
            lastNanos = System.nanoTime();
        }

        synchronized boolean fired() {
            return fired;
        }

        synchronized void stop() {
            stopped = true;
            patrol.interrupt();
            if (interruptedCaller) {
                Thread.interrupted();
            }
        }

        private void patrol() {
            try {
                long quiet;
                while ((quiet = System.nanoTime() - lastNanos) < limitNanos) {
                    Thread.sleep(Duration.ofNanos(limitNanos - quiet));
                }
                fire();
            } catch (InterruptedException done) {
                // the call ended first
            }
        }

        private synchronized void fire() {
            if (stopped) {
                return;
            }
            fired = true;
            if (stream == null) {
                interruptedCaller = true;
                caller.interrupt();
                return;
            }
            try {
                stream.close();
            } catch (IOException ignored) {
                // closing is all it can do
            }
        }
    }

    private static long elapsedMs(long startNanos) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
    }

    @Override
    public String provider() {
        return "ollama";
    }

    @Override
    public String model() {
        return model;
    }
}
