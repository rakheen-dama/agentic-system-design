package com.agenticsystemdesign.agentsandharnesses.gateway;

import com.agenticsystemdesign.agentsandharnesses.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.agentsandharnesses.gateway.ModelResponse.Usage;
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
 * A local model through Ollama's REST API ({@code POST /api/chat}), with tools. Tool definitions go in
 * {@code tools}; the model's requests come back in {@code message.tool_calls} with parsed arguments; a result goes
 * back as a {@code {role: tool, tool_name, content}} message. Ollama gives tool calls no id, so this adapter makes
 * one: the harness pairs each result with its call by id. {@code prompt_eval_cached_count} says how much of the
 * prompt the prefix cache supplied.
 */
public class OllamaModel implements ModelAdapter {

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
        long start = System.nanoTime();
        try {
            JsonNode res = http.post().uri("/api/chat").contentType(MediaType.APPLICATION_JSON).body(body(request))
                    .exchange((req, response) -> {
                        String text = new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8);
                        if (response.getStatusCode().isError()) {
                            throw ModelException.forStatus(response.getStatusCode().value(),
                                    retryAfter(response.getHeaders()),
                                    "Ollama returned " + response.getStatusCode().value() + ": " + text);
                        }
                        return json.readTree(text);
                    });
            return parse(res, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
        } catch (ResourceAccessException e) {
            throw ModelException.network("Ollama is not reachable at " + baseUrl + " (is `ollama serve` running?)", e);
        } catch (tools.jackson.core.JacksonException e) {
            throw ModelException.network("Ollama's response could not be read: " + e.getOriginalMessage(), e);
        }
    }

    Map<String, Object> body(ModelRequest request) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("stream", false);
        body.put("think", request.think());
        body.put("messages", request.messages().stream().map(this::message).toList());
        if (!request.tools().isEmpty()) {
            body.put("tools", request.tools().stream().map(t -> Map.of("type", "function", "function",
                    Map.of("name", t.name(), "description", t.description(), "parameters", t.parameters()))).toList());
        }
        body.put("options", Map.of("num_ctx", numCtx, "num_predict", request.maxOutputTokens()));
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
        boolean hitLength = "length".equals(res.path("done_reason").asString(""));
        FinishReason finish = !calls.isEmpty() ? FinishReason.TOOL_CALLS
                : hitLength ? FinishReason.LENGTH : FinishReason.STOP;
        Usage usage = new Usage(res.path("prompt_eval_count").asInt(0), res.path("eval_count").asInt(0),
                res.path("prompt_eval_cached_count").asInt(0), 0);
        return new ModelResponse("ollama", model, content, msg.path("thinking").asString(""), calls, finish, usage,
                totalMs, 0);
    }

    private static Duration retryAfter(HttpHeaders headers) {
        String value = headers.getFirst(HttpHeaders.RETRY_AFTER);
        try {
            return value == null ? null : Duration.ofSeconds(Long.parseLong(value.trim()));
        } catch (NumberFormatException e) {
            return null;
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
