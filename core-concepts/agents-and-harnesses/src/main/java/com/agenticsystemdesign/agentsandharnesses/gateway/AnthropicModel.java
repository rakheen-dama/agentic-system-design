package com.agenticsystemdesign.agentsandharnesses.gateway;

import com.agenticsystemdesign.agentsandharnesses.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.agentsandharnesses.gateway.ModelResponse.Usage;
import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.errors.AnthropicIoException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.models.ErrorType;
import com.anthropic.models.beta.messages.BetaCacheControlEphemeral;
import com.anthropic.models.beta.messages.BetaContentBlock;
import com.anthropic.models.beta.messages.BetaContentBlockParam;
import com.anthropic.models.beta.messages.BetaMessage;
import com.anthropic.models.beta.messages.BetaMessageParam;
import com.anthropic.models.beta.messages.BetaStopReason;
import com.anthropic.models.beta.messages.BetaTextBlockParam;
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
 * Claude through the official Java SDK. Opt in with {@code agent.model.provider=anthropic} and an
 * {@code ANTHROPIC_API_KEY}; every task stays under {@code agent.budget-usd}.
 *
 * <p>Prompt caching is turned on in the request: a cache breakpoint on the system prompt (tools and instructions are
 * the stable prefix) and automatic caching of the conversation tail, so each turn reads the turns before it from the
 * cache. Usage reports cache reads and writes, priced separately. Thinking is off; the SDK's own retries are off
 * (retrying is the gateway's job). Same code path as context-engineering's adapter, without compaction.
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
        AnthropicClient client = AnthropicOkHttpClient.builder().fromEnv().maxRetries(0).timeout(timeout).build();
        return new AnthropicModel(client, json, model, contextWindow);
    }

    @Override
    public ModelResponse complete(ModelRequest request) {
        long start = System.nanoTime();
        BetaMessage message;
        try {
            message = client.beta().messages().create(params(request));
        } catch (AnthropicServiceException e) {
            boolean retryable = e.type().map(TRANSIENT::contains).orElse(false) || e.statusCode() == 429
                    || e.statusCode() >= 500;
            throw new ModelException(e.statusCode(), retryable, retryAfter(e), "Anthropic returned " + e.statusCode()
                    + e.type().map(t -> " (" + t + ")").orElse("") + ": " + e.getMessage(), e);
        } catch (AnthropicIoException e) {
            throw ModelException.network("Anthropic API not reachable: " + e.getMessage(), e);
        }
        return parse(message, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
    }

    MessageCreateParams params(ModelRequest request) {
        MessageCreateParams.Builder b = MessageCreateParams.builder()
                .model(model)
                .maxTokens(request.maxOutputTokens())
                .cacheControl(BetaCacheControlEphemeral.builder().build())
                .thinking(BetaThinkingConfigDisabled.builder().build());
        List<BetaTextBlockParam> system = new ArrayList<>();
        List<BetaMessageParam> messages = new ArrayList<>();
        String role = null;
        List<BetaContentBlockParam> blocks = new ArrayList<>();
        for (Message m : request.messages()) {
            if (m.role() == Message.Role.SYSTEM && messages.isEmpty() && blocks.isEmpty()) {
                system.add(BetaTextBlockParam.builder().text(m.content()).build());
                continue;
            }
            // Claude alternates user and assistant; tool results and later user notes go in user turns.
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
            int last = system.size() - 1;
            system.set(last, system.get(last).toBuilder().cacheControl(BetaCacheControlEphemeral.builder().build())
                    .build());
            b.systemOfBetaTextBlockParams(system);
        }
        b.messages(messages);
        request.tools().forEach(t -> b.addTool(tool(t)));
        return b.build();
    }

    private List<BetaContentBlockParam> blocks(Message m) {
        List<BetaContentBlockParam> out = new ArrayList<>();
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
        if (schema.getOrDefault("properties", Map.of()) instanceof Map<?, ?> p) {
            p.forEach((k, v) -> props.putAdditionalProperty(String.valueOf(k), JsonValue.from(v)));
        }
        BetaTool.InputSchema.Builder input = BetaTool.InputSchema.builder().properties(props.build());
        if (schema.get("required") instanceof List<?> required) {
            input.required(required.stream().map(String::valueOf).toList());
        }
        // The same closed schema the harness validates against (the SDK doesn't add it; found by review).
        if (Boolean.FALSE.equals(schema.get("additionalProperties"))) {
            input.putAdditionalProperty("additionalProperties", JsonValue.from(false));
        }
        return BetaTool.builder().name(t.name()).description(t.description()).inputSchema(input.build()).build();
    }

    private ModelResponse parse(BetaMessage message, long totalMs) {
        StringBuilder content = new StringBuilder();
        List<ToolCall> calls = new ArrayList<>();
        for (BetaContentBlock block : message.content()) {
            block.text().ifPresent(t -> content.append(t.text()));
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
        boolean hitLength = message.stopReason().map(BetaStopReason.MAX_TOKENS::equals).orElse(false);
        FinishReason finish = !calls.isEmpty() ? FinishReason.TOOL_CALLS
                : hitLength ? FinishReason.LENGTH : FinishReason.STOP;
        return new ModelResponse("anthropic", model, content.toString(), "", calls, finish,
                new Usage(input, (int) u.outputTokens(), cacheRead, cacheWrite), totalMs, 0);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> map(JsonNode node) {
        return node == null ? new LinkedHashMap<>() : json.convertValue(node, Map.class);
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
