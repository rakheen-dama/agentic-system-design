package com.agenticsystemdesign.agentsandharnesses.gateway;

import com.agenticsystemdesign.agentsandharnesses.contracts.ChatMessage;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelAdapter;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelCallException;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelCallException.Kind;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelReply;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolCall;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolDefinition;
import com.agenticsystemdesign.agentsandharnesses.contracts.Usage;
import java.net.ConnectException;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * A local model through Ollama's REST API ({@code POST /api/chat}, not streamed), with tools.
 *
 * <p>Guarantees: a cancelled run doesn't wait for the model. The JDK client's request factory sends asynchronously
 * and waits on a future, so an interrupt cancels the request and returns at once. Every failure is a
 * {@link ModelCallException} whose kind says whether it cost nothing. Reasoning ({@code message.thinking}) never
 * reaches {@code text}. Arguments travel as JSON trees, so a JSON null stays null both ways.
 *
 * <p>Wire notes: tool calls come back with parsed arguments and no id (the gateway assigns one). A tool result goes
 * back as {@code {role: tool, tool_name, content}}. {@code prompt_eval_cached_count} is the prefix-cache reuse.
 * {@code num_predict} is the reply cap; Ollama's MLX runner ignores {@code num_ctx}, so the app budgets the window.
 * A tool call the model wrote but Ollama's parser couldn't read comes back as a 500 with the parser's error and no
 * reply: that 500 alone is {@link Kind#MALFORMED_TOOL_CALL}, something the model can fix.
 */
public class OllamaModel implements ModelAdapter {

    private static final JsonMapper JSON = JsonMapper.shared();

    /**
     * How a 500's error begins when Ollama couldn't parse the model's tool call (it logs "... tool call parsing
     * failed" and sends the parser's error). qwen3.5's parser reads XML tool calls and fails with Go's
     * {@code XML syntax error on line 3: element <function> closed by </parameter>} (seen live, Ollama 0.40.22);
     * the template-based parser of older models with {@code error parsing tool call: raw='...', err=...}.
     */
    private static final List<String> TOOL_CALL_PARSE_ERRORS = List.of("XML syntax error", "error parsing tool call");

    private final RestClient http;
    private final String baseUrl;
    private final String model;
    private final int contextWindow;
    private final boolean think;

    public OllamaModel(String baseUrl, String model, int contextWindow, boolean think, Duration connectTimeout,
                       Duration responseTimeout) {
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(connectTimeout).build());
        factory.setReadTimeout(responseTimeout);
        // No password: it is never sent, and errors quote the URL.
        this.baseUrl = baseUrl.replaceFirst("^(\\w+://)[^/?#]*@", "$1");
        if (this.baseUrl.contains("@")) { // a password with a / in it, or a path? Nobody can tell, so it isn't quoted
            throw new IllegalArgumentException("Ollama's URL has an @ behind its host, or no http:// in front. "
                    + "Leave out a user name and password: they are never sent.");
        }
        this.http = RestClient.builder().baseUrl(this.baseUrl).requestFactory(factory).build();
        this.model = model;
        this.contextWindow = contextWindow;
        this.think = think;
    }

    @Override
    public ModelReply complete(ModelRequest request) {
        String body = body(request); // before the call: a bad request never reaches Ollama
        try {
            JsonNode reply = http.post().uri("/api/chat").contentType(MediaType.APPLICATION_JSON).body(body)
                    .exchange((req, response) -> {
                        String text = new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8);
                        if (response.getStatusCode().isError()) {
                            throw forStatus(response.getStatusCode().value(), retryAfterMillis(response.getHeaders()),
                                    text);
                        }
                        return JSON.readTree(text);
                    });
            return parse(reply);
        } catch (ResourceAccessException e) {
            if (Thread.currentThread().isInterrupted()) {
                throw new ModelCallException(Kind.SERVER_ERROR, "the call was interrupted (run cancelled)", 0, e);
            }
            boolean neverArrived = causedBy(e, ConnectException.class) || causedBy(e, HttpConnectTimeoutException.class);
            throw new ModelCallException(neverArrived ? Kind.UNREACHABLE : Kind.SERVER_ERROR,
                    "Ollama at " + baseUrl + ": " + e.getMessage(), 0, e);
        } catch (JacksonException e) {
            throw new ModelCallException(Kind.SERVER_ERROR, "Ollama's reply is not JSON: " + e.getOriginalMessage(), 0, e);
        }
    }

    String body(ModelRequest request) {
        ObjectNode body = JSON.createObjectNode();
        body.put("model", model);
        body.put("stream", false);
        body.put("think", think);
        ArrayNode messages = body.putArray("messages");
        Map<String, String> toolNames = new HashMap<>(); // call id -> tool name: Ollama pairs results by name
        for (ChatMessage m : request.messages()) {
            ObjectNode out = messages.addObject();
            out.put("role", m.role().name().toLowerCase(Locale.ROOT));
            out.put("content", m.content());
            if (!m.toolCalls().isEmpty()) {
                ArrayNode calls = out.putArray("tool_calls");
                for (ToolCall call : m.toolCalls()) {
                    toolNames.put(call.id(), call.name());
                    ObjectNode function = calls.addObject().put("type", "function").putObject("function");
                    function.put("name", call.name());
                    function.set("arguments", argumentsObject(call.argumentsJson()));
                }
            }
            if (m.role() == ChatMessage.Role.TOOL) {
                out.put("tool_name", toolNames.getOrDefault(m.toolCallId(), ""));
            }
        }
        if (!request.tools().isEmpty()) {
            ArrayNode tools = body.putArray("tools");
            for (ToolDefinition tool : request.tools()) {
                ObjectNode function = tools.addObject().put("type", "function").putObject("function");
                function.put("name", tool.name());
                function.put("description", tool.description());
                function.set("parameters", schema(tool));
            }
        }
        body.putObject("options").put("num_ctx", contextWindow).put("num_predict", request.maxOutputTokens());
        return JSON.writeValueAsString(body);
    }

    private static ModelReply parse(JsonNode reply) {
        if (reply.hasNonNull("error")) {
            throw new ModelCallException(Kind.SERVER_ERROR, "Ollama error: " + reply.get("error").asString(""));
        }
        JsonNode message = reply.path("message");
        if (!message.isObject()) {
            // An empty or cut-off body (a proxy, a crashed runner): generation may have run, so not a free reply.
            throw new ModelCallException(Kind.SERVER_ERROR, "Ollama's reply has no message: " + reply);
        }
        List<ToolCall> calls = new ArrayList<>();
        for (JsonNode call : message.path("tool_calls")) {
            JsonNode function = call.path("function");
            JsonNode arguments = function.path("arguments");
            String id = call.path("id").asString("");
            // Usually an object; a string means Ollama couldn't parse it, so keep the raw text for the tool's error.
            String argumentsJson = arguments.isString() ? arguments.asString() : arguments.toString();
            calls.add(new ToolCall(id.isBlank() ? null : id, function.path("name").asString(""), argumentsJson));
        }
        var usage = new Usage(reply.path("prompt_eval_count").asInt(0), reply.path("eval_count").asInt(0),
                reply.path("prompt_eval_cached_count").asInt(0), 0, 0, 0); // Ollama reports no cache writes
        return new ModelReply(message.path("content").asString(""), calls, usage,
                reply.path("done_reason").asString(""));
    }

    private static JsonNode schema(ToolDefinition tool) {
        try {
            return JSON.readTree(tool.parametersJsonSchema());
        } catch (JacksonException e) {
            throw new ModelCallException(Kind.BAD_REQUEST, "the schema of tool " + tool.name() + " is not JSON", 0, e);
        }
    }

    /** Ollama wants an object. A garbled call is replayed as {} (its tool result already says what was wrong). */
    private static JsonNode argumentsObject(String argumentsJson) {
        try {
            JsonNode node = JSON.readTree(argumentsJson);
            return node != null && node.isObject() ? node : JSON.createObjectNode();
        } catch (JacksonException e) {
            return JSON.createObjectNode();
        }
    }

    private static ModelCallException forStatus(int status, long retryAfterMillis, String body) {
        Optional<String> parseError = status == 500 ? toolCallParseError(body) : Optional.empty();
        if (parseError.isPresent()) {
            return new ModelCallException(Kind.MALFORMED_TOOL_CALL, "Ollama could not parse the model's tool call ("
                    + parseError.get() + ")", 0, null);
        }
        Kind kind = switch (status) {
            case 429 -> Kind.RATE_LIMITED;
            case 503, 529 -> Kind.OVERLOADED; // Ollama answers 503 when its queue is full
            default -> status >= 500 ? Kind.SERVER_ERROR : Kind.BAD_REQUEST;
        };
        return new ModelCallException(kind, "Ollama returned " + status + ": " + body, retryAfterMillis, null);
    }

    /** The parser's error, if {@code body} is Ollama saying it couldn't parse the model's tool call. */
    private static Optional<String> toolCallParseError(String body) {
        try {
            JsonNode reply = JSON.readTree(body);
            String error = reply == null ? "" : reply.path("error").asString("");
            return TOOL_CALL_PARSE_ERRORS.stream().anyMatch(error::startsWith) ? Optional.of(error) : Optional.empty();
        } catch (JacksonException e) {
            return Optional.empty();
        }
    }

    private static long retryAfterMillis(HttpHeaders headers) {
        String value = headers.getFirst(HttpHeaders.RETRY_AFTER);
        try {
            return value == null ? 0 : Long.parseLong(value.trim()) * 1000;
        } catch (NumberFormatException e) {
            return 0; // an HTTP-date: fall back to the gateway's backoff
        }
    }

    private static boolean causedBy(Throwable e, Class<? extends Throwable> type) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (type.isInstance(t)) {
                return true;
            }
        }
        return false;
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
        return contextWindow;
    }
}
