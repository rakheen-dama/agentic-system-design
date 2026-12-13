package com.agenticsystemdesign.evals.gateway;

import com.agenticsystemdesign.evals.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.evals.gateway.ModelResponse.Timings;
import com.agenticsystemdesign.evals.gateway.ModelResponse.Usage;
import com.agenticsystemdesign.evals.tokens.TokenEstimator;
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
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A local model through Ollama's REST API ({@code POST /api/chat}), with tools.
 *
 * <p>The wire format, per Ollama's tool-calling docs: tool definitions go in {@code tools} as
 * {@code {type: function, function: {name, description, parameters}}}; the model's requests come back in
 * {@code message.tool_calls} with the arguments already parsed into an object; a result goes back as a
 * {@code {role: tool, tool_name, content}} message. Ollama gives tool calls no id, so this adapter makes one: the
 * harness needs it to pair each result with its call.
 *
 * <p>A tool call the model garbled so badly Ollama's parser can't read it comes back as a 500 with the parser's
 * error and no reply: that 500 is {@link ModelException#malformedToolCall}, a mistake the model can fix.
 *
 * <p>Ollama reports prefill ({@code prompt_eval_duration}) and decode ({@code eval_duration}) separately, and how
 * much of the prompt its prefix cache supplied ({@code prompt_eval_cached_count}): the numbers the cache lab needs.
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
        this.http = builder.baseUrl(baseUrl).requestFactory(factory).build();
        this.json = json;
        this.baseUrl = baseUrl;
        this.model = model;
        this.numCtx = numCtx;
    }

    @Override
    public ModelResponse complete(ModelRequest request) {
        Map<String, Object> body = chatBody(request);
        long start = System.nanoTime();
        try {
            JsonNode res = http.post().uri("/api/chat").contentType(MediaType.APPLICATION_JSON).body(body)
                    .exchange((req, response) -> {
                        String text = new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8);
                        if (response.getStatusCode().value() == 500) {
                            toolCallParseError(text).ifPresent(error -> {
                                throw ModelException.malformedToolCall(error);
                            });
                        }
                        if (response.getStatusCode().isError()) {
                            throw ModelException.forStatus(response.getStatusCode().value(),
                                    retryAfter(response.getHeaders()),
                                    "Ollama returned " + response.getStatusCode().value() + ": " + text);
                        }
                        return json.readTree(text);
                    });
            return parse(res, elapsedMs(start));
        } catch (ResourceAccessException e) {
            throw ModelException.network("Ollama is not reachable at " + baseUrl + " (is `ollama serve` running?)",
                    e);
        } catch (tools.jackson.core.JacksonException e) {
            // A 200 whose body isn't JSON (cut off mid-response): retryable, and it may have used the model.
            throw ModelException.network("Ollama's response could not be read: " + e.getOriginalMessage(), e);
        }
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
        body.put("stream", false);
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

    private ModelResponse parse(JsonNode res, long totalMs) {
        if (res.has("error")) {
            throw ModelException.forStatus(500, null, "Ollama error: " + res.get("error").asString());
        }
        JsonNode msg = res.path("message");
        String content = msg.path("content").asString("");
        String thinking = msg.path("thinking").asString("");
        List<ToolCall> calls = new ArrayList<>();
        for (JsonNode c : msg.path("tool_calls")) {
            JsonNode fn = c.path("function");
            JsonNode args = fn.path("arguments");
            String id = c.path("id").asString("");
            if (id.isEmpty()) {
                id = "call_" + UUID.randomUUID().toString().substring(0, 8);
            }
            // Ollama parses the arguments; a string here means it couldn't, so keep the raw text for the error.
            calls.add(args.isObject()
                    ? new ToolCall(id, fn.path("name").asString(""), args, args.toString())
                    : new ToolCall(id, fn.path("name").asString(""), null, args.asString(args.toString())));
        }
        int input = res.path("prompt_eval_count").asInt(0);
        int cached = res.path("prompt_eval_cached_count").asInt(0);
        int output = res.path("eval_count").asInt(0);
        int reasoningTokens = thinking.isEmpty() ? 0 : Math.min(output, TokenEstimator.estimate(thinking));
        boolean hitLength = "length".equals(res.path("done_reason").asString(""));
        Timings timings = new Timings(nanosToMs(res.path("load_duration").asLong(-1)),
                nanosToMs(res.path("prompt_eval_duration").asLong(-1)),
                nanosToMs(res.path("eval_duration").asLong(-1)), totalMs);
        return new ModelResponse("ollama", model, content, thinking, calls,
                FinishReason.of(hitLength, !calls.isEmpty(), content, thinking),
                new Usage(input, output, cached, 0, reasoningTokens), timings, 0);
    }

    /**
     * The parser's error, if a 500's body is Ollama saying it couldn't parse the model's tool call. qwen3.5's parser
     * reads XML tool calls and fails with Go's {@code XML syntax error on line 3: element <function> closed by
     * </parameter>} (seen live in agents-and-harnesses, Ollama 0.40.22); older template parsers with
     * {@code error parsing tool call: raw='...'}.
     */
    private java.util.Optional<String> toolCallParseError(String body) {
        try {
            String error = json.readTree(body).path("error").asString("");
            return TOOL_CALL_PARSE_ERRORS.stream().anyMatch(error::startsWith)
                    ? java.util.Optional.of(error) : java.util.Optional.empty();
        } catch (tools.jackson.core.JacksonException e) {
            return java.util.Optional.empty();
        }
    }

    private static Duration retryAfter(HttpHeaders headers) {
        String value = headers.getFirst(HttpHeaders.RETRY_AFTER);
        if (value == null) {
            return null;
        }
        try {
            return Duration.ofSeconds(Long.parseLong(value.trim()));
        } catch (NumberFormatException e) {
            try { // RFC 9110 also allows an HTTP-date
                var at = java.time.ZonedDateTime.parse(value.trim(), java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME);
                Duration wait = Duration.between(java.time.Instant.now(), at.toInstant());
                return wait.isNegative() ? Duration.ZERO : wait;
            } catch (java.time.format.DateTimeParseException notADate) {
                return null;
            }
        }
    }

    private static long elapsedMs(long startNanos) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
    }

    private static long nanosToMs(long nanos) {
        return nanos < 0 ? -1 : TimeUnit.NANOSECONDS.toMillis(nanos);
    }

    /**
     * Asks Ollama to drop this model from memory now (a request with {@code keep_alive: 0}). The registry calls it
     * before another local model is used, so the laptop never holds two (CLAUDE.md "Memory").
     */
    public void unload() {
        try {
            http.post().uri("/api/generate").body(Map.of("model", model, "keep_alive", 0)).retrieve().toBodilessEntity();
        } catch (RuntimeException e) {
            // Nothing to unload, or Ollama is down: either way the model isn't using memory we can free.
        }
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
