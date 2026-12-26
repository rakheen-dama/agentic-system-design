package com.agenticsystemdesign.contextengineering.gateway;

import com.agenticsystemdesign.contextengineering.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.contextengineering.gateway.ModelResponse.Timings;
import com.agenticsystemdesign.contextengineering.gateway.ModelResponse.Usage;
import com.agenticsystemdesign.contextengineering.tokens.TokenEstimator;
import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.core.LogLevel;
import com.anthropic.errors.AnthropicException;
import com.anthropic.errors.AnthropicInvalidDataException;
import com.anthropic.errors.AnthropicIoException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.models.ErrorType;
import com.anthropic.models.beta.AnthropicBeta;
import com.anthropic.models.beta.messages.BetaCacheControlEphemeral;
import com.anthropic.models.beta.messages.BetaCompactionBlockParam;
import com.anthropic.models.beta.messages.BetaCompactionConfig;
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
 * Claude through the official Java SDK's beta Messages API. Opt in with {@code agent.model.provider=anthropic}
 * and an {@code ANTHROPIC_API_KEY}; every run stays under {@code agent.budget-usd}.
 *
 * <p>What it adds to this lesson that Ollama can't:
 * <ul>
 *   <li><b>Prompt-cache accounting.</b> A breakpoint on the system prompt plus top-level automatic caching (the
 *       conversation tail), and usage that reports cache reads and writes, at their own prices.</li>
 *   <li><b>Provider compaction.</b> {@link #compact} sends the conversation with the {@code compaction} parameter
 *       (beta {@code compact-2026-09-04}) and gets back a summary block with a signature. Every later request
 *       that carries the block needs the same beta header, and must send the block exactly as it came.</li>
 * </ul>
 * Claude Haiku 5.5 rejects non-default sampling, so temperature is never sent. Thinking is off unless asked for
 * (allowed at the default effort). The SDK's own retries are off: retrying is the gateway's job.
 */
public class AnthropicModel implements ModelAdapter {

    private static final Set<ErrorType> TRANSIENT = Set.of(ErrorType.RATE_LIMIT_ERROR, ErrorType.OVERLOADED_ERROR,
            ErrorType.API_ERROR, ErrorType.TIMEOUT_ERROR);
    /**
     * Room for the summary. The docs say several thousand tokens, mostly for thinking, which is off here. The
     * Compactor reserves the same amount, so the budget and window checks see what this call can really spend.
     */
    public static final int COMPACTION_MAX_TOKENS = 2048;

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
    public ModelResponse complete(ModelRequest request) {
        return send(params(request).build());
    }

    @Override
    public ModelResponse compact(ModelRequest request, String instructions) {
        BetaCompactionConfig.Builder config = BetaCompactionConfig.builder();
        if (instructions != null && !instructions.isBlank()) {
            config.instructions(instructions);
        }
        MessageCreateParams params = params(request.withSchema(null))
                .maxTokens(Math.max(COMPACTION_MAX_TOKENS, request.maxOutputTokens()))
                .addBeta(AnthropicBeta.COMPACT_2026_09_04)
                .compaction(config.build())
                .build();
        return send(params);
    }

    private ModelResponse send(MessageCreateParams params) {
        long start = System.nanoTime();
        try {
            BetaMessage message = client.beta().messages().create(params);
            return parse(message, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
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
        boolean carriesCompaction = false;
        for (Message m : request.messages()) {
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
            carriesCompaction |= m.compaction() != null;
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
        if (carriesCompaction) {
            b.addBeta(AnthropicBeta.COMPACT_2026_09_04); // every request that carries the block needs the header
        }
        return b;
    }

    private List<BetaContentBlockParam> blocks(Message m) {
        List<BetaContentBlockParam> out = new ArrayList<>();
        if (m.compaction() != null) {
            out.add(BetaContentBlockParam.ofCompaction(BetaCompactionBlockParam.builder()
                    .content(m.compaction().content()).signature(m.compaction().signature()).build()));
            return out;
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

    private ModelResponse parse(BetaMessage message, long totalMs) {
        StringBuilder content = new StringBuilder();
        StringBuilder reasoning = new StringBuilder();
        List<ToolCall> calls = new ArrayList<>();
        CompactionBlock compaction = null;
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
            if (block.compaction().isPresent()) {
                var c = block.compaction().get();
                compaction = new CompactionBlock(c.content().orElse(""), c.signature().orElse(""));
            }
        }
        var u = message.usage();
        int cacheRead = u.cacheReadInputTokens().map(Long::intValue).orElse(0);
        int cacheWrite = u.cacheCreationInputTokens().map(Long::intValue).orElse(0);
        int input = (int) u.inputTokens() + cacheRead + cacheWrite;
        int output = (int) u.outputTokens();
        // A compaction call reports its tokens in usage.iterations; the top-level counts are zero.
        for (var it : u.iterations().orElse(List.of())) {
            if (it.isCompaction()) {
                var c = it.asCompaction();
                cacheRead += (int) c.cacheReadInputTokens();
                cacheWrite += (int) c.cacheCreationInputTokens();
                input += (int) (c.inputTokens() + c.cacheReadInputTokens() + c.cacheCreationInputTokens());
                output += (int) c.outputTokens();
            }
        }
        int reasoningTokens = reasoning.isEmpty() ? 0
                : Math.max(0, output - TokenEstimator.estimate(content.toString(), charsPerToken()));
        var stop = message.stopReason();
        boolean hitLength = stop.map(BetaStopReason.MAX_TOKENS::equals).orElse(false);
        FinishReason finish = stop.map(BetaStopReason.COMPACTION::equals).orElse(false) ? FinishReason.COMPACTION
                : FinishReason.of(hitLength, !calls.isEmpty(), content.toString(), reasoning.toString());
        return new ModelResponse("anthropic", model, content.toString(), reasoning.toString(), calls, finish,
                new Usage(input, output, cacheRead, cacheWrite, reasoningTokens), new Timings(-1, -1, -1, totalMs),
                compaction, 0);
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
    public boolean supportsCompaction() {
        return true;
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
