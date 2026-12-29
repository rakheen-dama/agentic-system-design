package com.agenticsystemdesign.mcp.gateway;

import com.agenticsystemdesign.mcp.gateway.ModelException.Kind;
import com.agenticsystemdesign.mcp.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.mcp.gateway.ModelResponse.Usage;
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
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A local model through Ollama's REST API ({@code POST /api/chat}). It translates a request into Ollama's JSON, the
 * answer back, and every way the call can fail into a {@link ModelException.Kind}.
 */
public class OllamaModel implements ModelAdapter {

    /**
     * How Ollama's error starts when it can't parse the tool call the model wrote; the status is 500, as for an outage.
     * Seen with qwen3.5 on Ollama 0.40.22: {@code XML syntax error on line 3: element <function> closed by ...}.
     */
    private static final List<String> TOOL_CALL_PARSE_ERRORS = List.of("XML syntax error", "error parsing tool call");

    private final RestClient http;
    private final JsonMapper json;
    private final String model;
    private final int numCtx;

    /** @param responseTimeout the longest a whole reply may take, waiting for other calls included */
    public OllamaModel(RestClient.Builder builder, JsonMapper json, String baseUrl, String model, int numCtx,
                       Duration connectTimeout, Duration responseTimeout) {
        // This request factory hangs up when the calling thread is interrupted, so Ollama stops working on the call.
        var requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(connectTimeout).build());
        requests.setReadTimeout(responseTimeout);
        // No password: it is never sent, and errors quote the URL.
        String url = baseUrl.replaceFirst("^(\\w+://)[^/?#]*@", "$1");
        if (url.contains("@")) { // a password with a / in it, or a path? Nobody can tell, so it isn't quoted
            throw new IllegalArgumentException("Ollama's URL has an @ behind its host, or no http:// in front. "
                    + "Leave out a user name and password: they are never sent.");
        }
        this.http = builder.clone().baseUrl(url).requestFactory(requests).build();
        this.json = json;
        this.model = model;
        this.numCtx = numCtx;
    }

    @Override
    public ModelResponse complete(ModelRequest request) {
        try {
            return http.post().uri("/api/chat").contentType(MediaType.APPLICATION_JSON).body(chatBody(request))
                    .exchange((sent, response) -> {
                        String body = new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8);
                        if (response.getStatusCode().isError()) {
                            throw refused(response.getStatusCode().value(), body);
                        }
                        return parse(json.readTree(body));
                    });
        } catch (RestClientException | JacksonException | IllegalArgumentException e) { // the last: a bad base URL
            throw broken(e);
        }
    }

    // ── Request ──────────────────────────────────────────────────────

    private Map<String, Object> chatBody(ModelRequest request) {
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
        body.put("options", options);
        body.put("messages", request.messages().stream().map(OllamaModel::message).toList());
        if (!request.tools().isEmpty()) {
            body.put("tools", request.tools().stream().map(tool -> function(Map.of("name", tool.name(),
                    "description", tool.description(), "parameters", tool.parameters()))).toList());
        }
        if (request.responseSchema() != null) {
            body.put("format", request.responseSchema());
        }
        return body;
    }

    private static Map<String, Object> message(Message m) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("role", m.role().name().toLowerCase(Locale.ROOT));
        out.put("content", m.content());
        if (m.hasToolCalls()) {
            out.put("tool_calls", m.toolCalls().stream().map(call -> function(Map.of("name", call.name(),
                    "arguments", call.arguments() != null ? call.arguments() : Map.of()))).toList());
        }
        if (m.role() == Message.Role.TOOL) {
            out.put("tool_name", m.toolName());
        }
        return out;
    }

    private static Map<String, Object> function(Map<String, Object> function) {
        return Map.of("type", "function", "function", function);
    }

    // ── Response ─────────────────────────────────────────────────────

    private ModelResponse parse(JsonNode body) {
        JsonNode message = body.path("message");
        if (!message.isObject()) {
            throw new ModelException(Kind.RETRYABLE, "no message in Ollama's answer: " + start(body.toString()), null);
        }
        String reasoning = message.path("thinking").asString("");
        List<ToolCall> calls = new ArrayList<>();
        message.path("tool_calls").forEach(call -> calls.add(toolCall(call)));
        // A turn cut off at its limit is cut off, also when tool calls came before the cut: none of them may run.
        FinishReason finish = body.path("done_reason").asString("").equals("length") ? FinishReason.LENGTH
                : !calls.isEmpty() ? FinishReason.TOOL_CALLS : FinishReason.STOP;

        int output = count(body, "eval_count");
        // Ollama counts reasoning as output and doesn't say how much of it there was, so that part is an estimate.
        Usage usage = new Usage(count(body, "prompt_eval_count"), output, count(body, "prompt_eval_cached_count"),
                Math.min(output, TokenEstimator.estimate(reasoning)));
        // Time queued behind other calls is in none of the three.
        long nanos = body.path("load_duration").asLong(0) + body.path("prompt_eval_duration").asLong(0)
                + body.path("eval_duration").asLong(0);
        return new ModelResponse(model, message.path("content").asString(""), reasoning, calls, finish, usage, 0,
                nanos == 0 ? -1 : TimeUnit.NANOSECONDS.toMillis(nanos), 0);
    }

    /** A count below zero would lower what a run is charged: it is read as none. */
    private static int count(JsonNode body, String field) {
        return Math.max(0, body.path(field).asInt(0));
    }

    private static ToolCall toolCall(JsonNode call) {
        JsonNode arguments = call.path("function").path("arguments");
        String id = call.path("id").asString("");
        return new ToolCall(id.isEmpty() ? "call_" + UUID.randomUUID().toString().substring(0, 8) : id,
                call.path("function").path("name").asString(""),
                arguments.isObject() ? arguments : null, arguments.asString(arguments.toString()));
    }

    // ── Failures ─────────────────────────────────────────────────────

    /** Ollama answered, with an error status. */
    private ModelException refused(int status, String body) {
        String message = "Ollama returned " + status + ": " + start(body);
        if (status == 500 && TOOL_CALL_PARSE_ERRORS.stream().anyMatch(errorIn(body)::startsWith)) {
            return new ModelException(Kind.MALFORMED_TOOL_CALL, message, null);
        }
        return new ModelException(status == 429 || status >= 500 ? Kind.RETRYABLE : Kind.REJECTED, message, null);
    }

    /** Enough of an answer to recognise it: the message goes into the log and the trace. */
    private static String start(String body) {
        return body.length() <= 300 ? body : body.substring(0, 300) + "... (cut)";
    }

    private String errorIn(String body) {
        try {
            return json.readTree(body).path("error").asString("");
        } catch (JacksonException e) {
            return "";
        }
    }

    /** No whole answer came back. Never quotes the exception: its text holds the URL. */
    private static ModelException broken(RuntimeException e) {
        boolean interrupted = Thread.currentThread().isInterrupted(); // Spring calls this a network failure too
        for (Throwable cause = e; cause != null && !interrupted; cause = cause.getCause()) {
            interrupted = cause instanceof InterruptedException;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
            return new ModelException(Kind.CANCELLED, "interrupted while waiting for Ollama", e);
        }
        Throwable reason = e.getCause() != null ? e.getCause() : e; // Spring wraps what went wrong
        String kind = reason.getClass().getSimpleName();
        return new ModelException(Kind.RETRYABLE, "no answer from Ollama (is it running?): " + kind, e);
    }

    @Override
    public String model() {
        return model;
    }
}
