package com.agenticsystemdesign.personalassistant.gateway;

import com.agenticsystemdesign.personalassistant.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.personalassistant.gateway.ModelResponse.Timings;
import com.agenticsystemdesign.personalassistant.gateway.ModelResponse.Usage;
import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.core.LogLevel;
import com.anthropic.core.ObjectMappers;
import com.anthropic.errors.AnthropicException;
import com.anthropic.errors.AnthropicInvalidDataException;
import com.anthropic.errors.AnthropicIoException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.helpers.BetaMessageAccumulator;
import com.anthropic.models.ErrorType;
import com.anthropic.models.beta.messages.BetaCacheControlEphemeral;
import com.anthropic.models.beta.messages.BetaContentBlock;
import com.anthropic.models.beta.messages.BetaContentBlockParam;
import com.anthropic.models.beta.messages.BetaJsonOutputFormat;
import com.anthropic.models.beta.messages.BetaMessage;
import com.anthropic.models.beta.messages.BetaMessageParam;
import com.anthropic.models.beta.messages.BetaOutputConfig;
import com.anthropic.models.beta.messages.BetaStopReason;
import com.anthropic.models.beta.messages.BetaTextBlockParam;
import com.anthropic.models.beta.messages.BetaThinkingConfigAdaptive;
import com.anthropic.models.beta.messages.BetaThinkingConfigDisabled;
import com.anthropic.models.beta.messages.BetaTool;
import com.anthropic.models.beta.messages.BetaToolResultBlockParam;
import com.anthropic.models.beta.messages.BetaToolUseBlockParam;
import com.anthropic.models.beta.messages.MessageCreateParams;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Claude through the official Java SDK's beta Messages API (opt in, with {@code ANTHROPIC_API_KEY}), streamed: text
 * deltas go to the sink as they arrive and the SDK's accumulator builds the whole message. A cache breakpoint on the
 * system prompt plus automatic caching; usage reports cache reads and writes. Claude Haiku 5.5 rejects non-default
 * sampling, so temperature is never sent. The SDK's retries are off: retrying is the gateway's. (Adapted from the
 * evals module's non-streaming adapter.)
 */
public class AnthropicModel implements ModelAdapter {

    private static final Set<ErrorType> TRANSIENT = Set.of(ErrorType.RATE_LIMIT_ERROR, ErrorType.OVERLOADED_ERROR,
            ErrorType.API_ERROR, ErrorType.TIMEOUT_ERROR);
    private final AnthropicClient client;
    private final JsonMapper json;
    private final String model;
    private final int contextWindow;

    public AnthropicModel(AnthropicClient client, JsonMapper json, String model, int contextWindow) {
        this.client = client;
        this.json = json;
        this.model = model;
        this.contextWindow = contextWindow;
    }

    public static AnthropicModel fromEnv(String model, int contextWindow, Duration timeout, JsonMapper json) {
        try {
            AnthropicClient client = AnthropicOkHttpClient.builder().fromEnv().maxRetries(0).timeout(timeout)
                    .logLevel(LogLevel.OFF).build(); // ANTHROPIC_LOG prints the text of errors: it can hold the key
            return new AnthropicModel(client, json, model, contextWindow);
        } catch (RuntimeException e) { // its text can quote what it couldn't read in the credential's settings
            throw new ModelException(-1, false, null, "the Claude client can't be made (" + e.getClass().getSimpleName()
                    + "): check the ANTHROPIC_ settings and the credential profile", null);
        }
    }

    @Override
    public ModelResponse complete(ModelRequest request, DeltaSink sink) {
        return send(request, sink, request.responseSchema() == null);
    }

    private ModelResponse send(ModelRequest request, DeltaSink sink, boolean streamText) {
        MessageCreateParams params = params(request).build();
        long start = System.nanoTime();
        long[] ttft = {-1};
        try (var stream = client.beta().messages().createStreaming(params)) {
            BetaMessageAccumulator accumulator = BetaMessageAccumulator.create();
            stream.stream().forEach(event -> {
                accumulator.accumulate(event);
                event.contentBlockDelta().flatMap(d -> d.delta().text()).ifPresent(t -> {
                    if (ttft[0] < 0) {
                        ttft[0] = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
                    }
                    if (streamText) {
                        sink.text(t.text());
                    }
                });
            });
            return parse(request, whole(accumulator), ttft[0],
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
        } catch (AnthropicException | IllegalArgumentException e) { // the last: a key that can't be a header
            throw failure(e);
        }
    }

    MessageCreateParams.Builder params(ModelRequest request) {
        MessageCreateParams.Builder b = MessageCreateParams.builder()
                .model(model)
                .maxTokens(request.maxOutputTokens())
                // Automatic caching of the conversation tail: each turn reads the turns before it from the cache.
                .cacheControl(BetaCacheControlEphemeral.builder().build());
        List<BetaTextBlockParam> system = new ArrayList<>();
        List<BetaMessageParam> messages = new ArrayList<>();
        String role = null;
        List<BetaContentBlockParam> blocks = new ArrayList<>();
        for (Message m : SignedThinking.of(request).messages()) {
            if (m.role() == Message.Role.SYSTEM && messages.isEmpty() && blocks.isEmpty()) {
                system.add(BetaTextBlockParam.builder().text(m.content()).build());
                continue;
            }
            String r = m.role() == Message.Role.ASSISTANT ? "assistant" : "user";
            if (role != null && !role.equals(r)) {
                messages.add(toParam(role, blocks));
                blocks = new ArrayList<>();
            }
            role = r;
            blocks.addAll(blocks(m));
        }
        if (role != null) {
            messages.add(toParam(role, blocks));
        }
        if (!system.isEmpty()) {
            // Cache breakpoint on the last system block: instructions and tools are the stable prefix.
            int last = system.size() - 1;
            system.set(last, system.get(last).toBuilder().cacheControl(BetaCacheControlEphemeral.builder().build())
                    .build());
            b.systemOfBetaTextBlockParams(system);
        }
        b.messages(messages);
        boolean toolHistory = request.messages().stream().anyMatch(m -> m.hasToolCalls() || m.role() == Message.Role.TOOL);
        if (toolHistory && request.tools().isEmpty()) {
            // Fail here, clearly, rather than as a 400 from the API: tool history needs its tool definitions.
            throw new IllegalArgumentException("Call '" + request.purpose() + "' has tool calls in its history but "
                    + "defines no tools; send the tools that were used");
        }
        for (ToolDefinition t : request.tools()) {
            b.addTool(tool(t));
        }
        if (request.think()) {
            b.thinking(BetaThinkingConfigAdaptive.builder().build());
        } else {
            b.thinking(BetaThinkingConfigDisabled.builder().build());
        }
        if (request.responseSchema() != null) {
            BetaJsonOutputFormat.Schema.Builder schema = BetaJsonOutputFormat.Schema.builder();
            map(closed(request.responseSchema().deepCopy()))
                    .forEach((k, v) -> schema.putAdditionalProperty(k, JsonValue.from(v)));
            b.outputConfig(BetaOutputConfig.builder()
                    .format(BetaJsonOutputFormat.builder().schema(schema.build()).build()).build());
        }
        return b;
    }

    /** A turn's blocks in Claude's own form: thinking with its signature, text and tool calls, in their order. */
    static String storable(List<BetaContentBlock> blocks) {
        try {
            return ObjectMappers.jsonMapper().writeValueAsString(blocks.stream().map(BetaContentBlock::toParam).toList());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Claude's turn can't be stored", e);
        }
    }

    private static List<BetaContentBlockParam> stored(String blocks) {
        try {
            return ObjectMappers.jsonMapper().readValue(blocks, new TypeReference<>() { });
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("a stored turn can't be read", e);
        }
    }

    private List<BetaContentBlockParam> blocks(Message m) {
        List<BetaContentBlockParam> out = new ArrayList<>();
        if (m.replay() != null && m.replay().provider().equals(provider())) {
            return stored(m.replay().content());
        }
        if (m.role() == Message.Role.TOOL) {
            out.add(BetaContentBlockParam.ofToolResult(BetaToolResultBlockParam.builder()
                    .toolUseId(m.toolCallId()).content(m.content()).build()));
            return out;
        }
        if (!m.content().isBlank()) {
            out.add(BetaContentBlockParam.ofText(BetaTextBlockParam.builder().text(m.content()).build()));
        }
        for (ToolCall c : m.toolCalls()) {
            BetaToolUseBlockParam.Input.Builder input = BetaToolUseBlockParam.Input.builder();
            if (c.arguments() != null) {
                map(c.arguments()).forEach((k, v) -> input.putAdditionalProperty(k, JsonValue.from(v)));
            }
            out.add(BetaContentBlockParam.ofToolUse(BetaToolUseBlockParam.builder()
                    .id(c.id()).name(c.name()).input(input.build()).build()));
        }
        return out;
    }

    private static BetaMessageParam toParam(String role, List<BetaContentBlockParam> blocks) {
        return "assistant".equals(role) ? BetaMessageParam.ofAssistantOfContentBlockParams(blocks)
                : BetaMessageParam.ofUserOfContentBlockParams(blocks);
    }

    private BetaTool tool(ToolDefinition t) {
        Map<String, Object> schema = map(t.parameters());
        BetaTool.InputSchema.Properties.Builder props = BetaTool.InputSchema.Properties.builder();
        Object properties = schema.getOrDefault("properties", Map.of());
        if (properties instanceof Map<?, ?> p) {
            p.forEach((k, v) -> props.putAdditionalProperty(String.valueOf(k), JsonValue.from(v)));
        }
        BetaTool.InputSchema.Builder input = BetaTool.InputSchema.builder().properties(props.build());
        if (schema.get("required") instanceof List<?> required) {
            input.required(required.stream().map(String::valueOf).toList());
        }
        input.putAdditionalProperty("additionalProperties", JsonValue.from(false));
        return BetaTool.builder().name(t.name()).description(t.description()).inputSchema(input.build()).build();
    }

    private ModelResponse parse(ModelRequest request, BetaMessage message, long ttftMs, long totalMs) {
        StringBuilder content = new StringBuilder();
        StringBuilder reasoning = new StringBuilder();
        List<ToolCall> calls = new ArrayList<>();
        for (BetaContentBlock block : message.content()) {
            block.text().ifPresent(t -> content.append(t.text()));
            block.thinking().ifPresent(t -> reasoning.append(t.thinking()));
            if (block.toolUse().isPresent()) {
                var use = block.toolUse().get();
                @SuppressWarnings("unchecked")
                Map<String, Object> input = use.input(Map.class);
                JsonNode args = json.valueToTree(input);
                calls.add(new ToolCall(use.id(), use.name(), args, args.toString()));
            }
        }
        var u = message.usage();
        int cacheRead = u.cacheReadInputTokens().map(Long::intValue).orElse(0);
        int cacheWrite = u.cacheCreationInputTokens().map(Long::intValue).orElse(0);
        int input = (int) u.inputTokens() + cacheRead + cacheWrite;
        int output = (int) u.outputTokens();
        // Claude leaves the thinking's text out by default: what is left of the output beyond the answer is thinking.
        boolean thought = message.content().stream().anyMatch(b -> b.thinking().isPresent());
        int visible = TokenEstimator.estimate(content.toString(), charsPerToken()) + calls.stream()
                .mapToInt(c -> TokenEstimator.estimate(String.valueOf(c.arguments()), charsPerToken())).sum();
        int reasoningTokens = thought ? Math.max(0, output - visible) : 0;
        var stop = message.stopReason();
        if (stop.map(BetaStopReason.REFUSAL::equals).orElse(false)) {
            // A refused turn isn't an answer, even if text streamed before it: the harness stops the run instead.
            throw ModelException.forStatus(400, "the model refused to continue");
        }
        boolean hitLength = stop.map(BetaStopReason.MAX_TOKENS::equals).orElse(false);
        FinishReason finish = FinishReason.of(hitLength, !calls.isEmpty(), content.toString(), reasoning.toString());
        return new ModelResponse("anthropic", model, content.toString(), reasoning.toString(), calls, finish,
                new Usage(input, output, cacheRead, cacheWrite, reasoningTokens), new Timings(ttftMs, -1, -1, totalMs), 0,
                new Message.Replay(provider(), storable(message.content()), SignedThinking.of(request).prefix(),
                        reasoningTokens));
    }

    /**
     * Claude's structured output requires {@code additionalProperties: false} on every object in the schema; the
     * first run on Claude failed with a 400 for every schema here. Ollama doesn't need it, so the adapter adds it.
     */
    static JsonNode closed(JsonNode node) {
        if (node instanceof tools.jackson.databind.node.ObjectNode object) {
            if ("object".equals(object.path("type").asString(""))) {
                object.put("additionalProperties", false);
            }
            object.forEach(AnthropicModel::closed);
        } else if (node != null && node.isArray()) {
            node.forEach(AnthropicModel::closed);
        }
        return node;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> map(JsonNode node) {
        return node == null ? new LinkedHashMap<>() : json.convertValue(node, Map.class);
    }

    /** A stream without {@code message_stop} is no answer, though its status was 200. */
    private static BetaMessage whole(BetaMessageAccumulator accumulator) {
        try {
            return accumulator.message();
        } catch (IllegalStateException e) {
            throw ModelException.noAnswer("no answer from Anthropic: its stream ended too early", null);
        }
    }

    /**
     * Every failure of the SDK becomes ours, with its status, type and class name only: no cause and none of its text.
     * Messages and causes end up in logs and traces, the HTTP library can quote a header that it refuses, and an answer
     * can repeat the key.
     */
    private static ModelException failure(RuntimeException e) {
        if (e instanceof AnthropicServiceException answered) {
            int status = answered.statusCode();
            boolean transientType = answered.type().map(TRANSIENT::contains).orElse(false);
            return new ModelException(status, transientType || status == 429 || status >= 500, retryAfter(answered),
                    "Anthropic returned " + status + answered.type().map(t -> " " + t.value()).orElse(""), null);
        }
        if (e instanceof AnthropicIoException || e instanceof AnthropicInvalidDataException) {
            Throwable reason = e.getCause() != null ? e.getCause() : e;
            return ModelException.noAnswer("no answer from Anthropic: " + reason.getClass().getSimpleName(), e);
        }
        return new ModelException(-1, false, null, "the request to Anthropic can't be sent ("
                + e.getClass().getSimpleName() + "): is there a key, and does it hold a character that a header can't, "
                + "such as a line break?", null);
    }

    private static Duration retryAfter(AnthropicServiceException e) {
        return e.headers().values("retry-after").stream().findFirst().map(v -> {
            try {
                return Duration.ofSeconds(Long.parseLong(v.trim()));
            } catch (NumberFormatException nfe) {
                return null;
            }
        }).orElse(null);
    }

    /** Claude's tokenizer is denser than qwen's; measured in llm-fundamentals' README. */
    @Override
    public double charsPerToken() {
        return 2.5;
    }

    @Override
    public String provider() {
        return "anthropic";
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
