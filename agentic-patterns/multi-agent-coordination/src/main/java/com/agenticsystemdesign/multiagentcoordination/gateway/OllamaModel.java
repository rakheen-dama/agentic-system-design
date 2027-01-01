package com.agenticsystemdesign.multiagentcoordination.gateway;

import com.agenticsystemdesign.multiagentcoordination.gateway.ModelException.Kind;
import com.agenticsystemdesign.multiagentcoordination.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.multiagentcoordination.gateway.ModelResponse.Usage;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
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

    private final RestClient http;
    private final JsonMapper json;
    private final String model;
    private final int numCtx;

    /**
     * @param responseTimeout the longest a whole reply may take, waiting for other calls included: Spring's read timeout
     *                        runs from the sending of the request to the last byte of the body
     */
    public OllamaModel(RestClient.Builder builder, JsonMapper json, String baseUrl, String model, int numCtx,
                       Duration connectTimeout, Duration responseTimeout) {
        // This request factory hangs up when the calling thread is interrupted, so Ollama stops working on the call.
        var requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(connectTimeout).build());
        requests.setReadTimeout(responseTimeout);
        this.http = builder.clone().baseUrl(baseUrl).requestFactory(requests).build();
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
                            throw refused(response.getStatusCode().value());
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
        options.put("temperature", 0.0);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("stream", false);
        body.put("think", false);
        body.put("options", options);
        body.put("messages", request.messages().stream().map(OllamaModel::message).toList());
        if (request.responseSchema() != null) {
            body.put("format", request.responseSchema());
        }
        return body;
    }

    private static Map<String, Object> message(Message message) {
        return Map.of("role", message.role().name().toLowerCase(Locale.ROOT), "content", message.content());
    }

    // ── Response ─────────────────────────────────────────────────────

    private ModelResponse parse(JsonNode body) {
        JsonNode message = body.path("message");
        if (!message.isObject()) {
            throw new ModelException(Kind.RETRYABLE, "no message in Ollama's answer", null);
        }
        FinishReason finish = body.path("done_reason").asString("").equals("length") ? FinishReason.LENGTH
                : FinishReason.STOP;
        Usage usage = new Usage(count(body, "prompt_eval_count"), count(body, "eval_count"),
                count(body, "prompt_eval_cached_count"));
        // Time queued behind other calls is in none of the three.
        long nanos = body.path("load_duration").asLong(0) + body.path("prompt_eval_duration").asLong(0)
                + body.path("eval_duration").asLong(0);
        return new ModelResponse(model, message.path("content").asString(""), finish, usage, 0,
                nanos == 0 ? -1 : TimeUnit.NANOSECONDS.toMillis(nanos), 0);
    }

    /** A count below zero would lower what a run is charged: it is read as none. */
    private static int count(JsonNode body, String field) {
        return Math.max(0, body.path(field).asInt(0));
    }

    // ── Failures ─────────────────────────────────────────────────────

    /** Ollama answered, with an error status. Its text isn't quoted: it may repeat the prompt, and errors are logged. */
    private static ModelException refused(int status) {
        return new ModelException(status == 429 || status >= 500 ? Kind.RETRYABLE : Kind.REJECTED,
                "Ollama returned " + status, null);
    }

    /** No whole answer came back. The exception is neither quoted nor kept: its text has the URL, and perhaps a password. */
    private static ModelException broken(RuntimeException e) {
        boolean interrupted = Thread.currentThread().isInterrupted(); // Spring calls this a network failure too
        for (Throwable cause = e; cause != null && !interrupted; cause = cause.getCause()) {
            interrupted = cause instanceof InterruptedException;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
            return new ModelException(Kind.CANCELLED, "interrupted while waiting for Ollama", null);
        }
        Throwable reason = e.getCause() != null ? e.getCause() : e; // Spring wraps what went wrong
        String kind = reason.getClass().getSimpleName();
        return new ModelException(Kind.RETRYABLE, "no answer from Ollama (is it running?): " + kind, null);
    }

    @Override
    public String model() {
        return model;
    }
}
