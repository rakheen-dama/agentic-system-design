package com.agenticsystemdesign.personalassistant.gateway;

import com.agenticsystemdesign.personalassistant.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.personalassistant.gateway.ModelResponse.Timings;
import com.agenticsystemdesign.personalassistant.gateway.ModelResponse.Usage;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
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
 * as one JSON object per line: text and thinking pieces as they are generated, tool calls when complete, and the
 * token counts on the last line. Visible text goes to the sink as it arrives (the user's SSE stream); thinking
 * never does.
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
    private final int numCtx;

    public OllamaModel(RestClient.Builder builder, JsonMapper json, String baseUrl, String model, int numCtx,
                       Duration connectTimeout, Duration responseTimeout) {
        HttpClient client = HttpClient.newBuilder().connectTimeout(connectTimeout).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(responseTimeout);
        // No password: it is never sent, and errors quote the URL.
        this.baseUrl = baseUrl.replaceFirst("^(\\w+://)[^/?#]*@", "$1");
        if (this.baseUrl.contains("@")) { // a password with a / in it, or a path? Nobody can tell, so it isn't quoted
            throw new IllegalArgumentException("Ollama's URL has an @ behind its host, or no http:// in front. "
                    + "Leave out a user name and password: they are never sent.");
        }
        this.http = builder.baseUrl(this.baseUrl).requestFactory(factory).build();
        this.json = json;
        this.model = model;
        this.numCtx = numCtx;
    }

    @Override
    public ModelResponse complete(ModelRequest request, DeltaSink sink) {
        Map<String, Object> body = chatBody(request);
        long start = System.nanoTime();
        try {
            return http.post().uri("/api/chat").contentType(MediaType.APPLICATION_JSON).body(body)
                    .exchange((req, response) -> {
                        if (response.getStatusCode().isError()) {
                            String text = new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8);
                            String error = errorOf(text);
                            toolCallParseError(error).ifPresent(e -> {
                                throw ModelException.malformedToolCall(e);
                            });
                            throw ModelException.forStatus(response.getStatusCode().value(),
                                    "Ollama returned " + response.getStatusCode().value() + ": " + text);
                        }
                        try (var lines = new BufferedReader(
                                new InputStreamReader(response.getBody(), StandardCharsets.UTF_8))) {
                            return read(lines, sink, start, request.responseSchema() == null);
                        }
                    });
        } catch (ResourceAccessException e) {
            throw ModelException.network("Ollama is not reachable at " + baseUrl + " (is `ollama serve` running?)", e);
        } catch (tools.jackson.core.JacksonException e) {
            // A line that isn't JSON (cut off mid-response): retryable, and it may have used the model.
            throw ModelException.network("Ollama's response could not be read: " + e.getOriginalMessage(), e);
        }
    }

    private ModelResponse read(BufferedReader lines, DeltaSink sink, long start, boolean streamText)
            throws java.io.IOException {
        StringBuilder content = new StringBuilder();
        StringBuilder thinking = new StringBuilder();
        List<ToolCall> calls = new ArrayList<>();
        long ttft = -1;
        JsonNode last = null;
        String line;
        while ((line = lines.readLine()) != null) {
            if (line.isBlank()) {
                continue;
            }
            JsonNode chunk = json.readTree(line);
            if (chunk.has("error")) {
                String error = chunk.get("error").asString("");
                toolCallParseError(error).ifPresent(e -> {
                    throw ModelException.malformedToolCall(e);
                });
                throw ModelException.forStatus(500, "Ollama error: " + error);
            }
            JsonNode msg = chunk.path("message");
            String piece = msg.path("content").asString("");
            if (!piece.isEmpty()) {
                if (ttft < 0) {
                    ttft = elapsedMs(start);
                }
                content.append(piece);
                if (streamText) {
                    sink.text(piece);
                }
            }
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
        Timings timings = new Timings(ttft, nanosToMs(last.path("prompt_eval_duration").asLong(-1)),
                nanosToMs(last.path("eval_duration").asLong(-1)), elapsedMs(start));
        return new ModelResponse("ollama", model, content.toString(), thinking.toString(), calls,
                FinishReason.of(hitLength, !calls.isEmpty(), content.toString(), thinking.toString()),
                new Usage(input, output, cached, 0, reasoningTokens), timings, 0);
    }

    private ToolCall toolCall(JsonNode c) {
        JsonNode fn = c.path("function");
        JsonNode args = fn.path("arguments");
        String id = c.path("id").asString("");
        if (id.isEmpty()) {
            id = "call_" + UUID.randomUUID().toString().substring(0, 8);
        }
        // Ollama parses the arguments; a string here means it couldn't, so keep the raw text for the error.
        return args.isObject()
                ? new ToolCall(id, fn.path("name").asString(""), args, args.toString())
                : new ToolCall(id, fn.path("name").asString(""), null, args.asString(args.toString()));
    }

    Map<String, Object> chatBody(ModelRequest request) {
        Map<String, Object> options = new LinkedHashMap<>();
        options.put("num_ctx", numCtx);
        options.put("num_predict", request.maxOutputTokens());
        if (request.temperature() != null) {
            options.put("temperature", request.temperature());
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("stream", true);
        body.put("think", request.think());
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
        out.put("role", m.role().name().toLowerCase(Locale.ROOT));
        out.put("content", m.content());
        if (m.hasToolCalls()) {
            out.put("tool_calls", m.toolCalls().stream().map(c -> Map.of("type", "function", "function",
                    Map.of("name", c.name(), "arguments", c.arguments() != null ? c.arguments() : Map.of())))
                    .toList());
        }
        if (m.role() == Message.Role.TOOL) {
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
     * The parser's error, if Ollama says it couldn't parse the model's tool call. qwen3.5's parser reads XML tool calls
     * and fails with Go's {@code XML syntax error on line 3: ...} (seen live in agents-and-harnesses, Ollama 0.40).
     */
    private static Optional<String> toolCallParseError(String error) {
        return TOOL_CALL_PARSE_ERRORS.stream().anyMatch(error::startsWith) ? Optional.of(error) : Optional.empty();
    }

    private static long elapsedMs(long startNanos) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
    }

    private static long nanosToMs(long nanos) {
        return nanos < 0 ? -1 : TimeUnit.NANOSECONDS.toMillis(nanos);
    }

    @Override
    public String provider() {
        return "ollama";
    }

    @Override
    public String model() {
        return model;
    }

    @Override
    public int contextWindow() {
        return numCtx;
    }
}
