package com.agenticsystemdesign.deepresearchagent.gateway;

import com.agenticsystemdesign.deepresearchagent.gateway.ModelException.Kind;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelResponse.Usage;
import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.core.LogLevel;
import com.anthropic.errors.AnthropicException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.models.ErrorType;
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
import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Claude through the official Java SDK: opt-in, and real money. Text and tool calls, without thinking, so that it
 * compares like for like with the local model. A model that always thinks does so as little as it can (effort "low"), in room
 * of its own, and its turns go back as they came: thinking is signed, and Claude refuses a turn that was changed. The SDK's
 * own retries are off: {@link ModelGateway} retries, and pays for every try. It sets no cache breakpoints, so there are no
 * cache writes to price.
 */
public class AnthropicModel implements ModelAdapter {

    private static final Set<ErrorType> TRANSIENT = Set.of(ErrorType.RATE_LIMIT_ERROR, ErrorType.OVERLOADED_ERROR,
            ErrorType.API_ERROR, ErrorType.TIMEOUT_ERROR);

    /** Claude's tokenizer gives about 2.5 letters a token (measured in llm-fundamentals); the estimator counts on 4. */
    private static final double DENSER = 1.6;
    private static final int TOKENS_FOR_STRUCTURED_OUTPUT = 300;
    private static final BetaStopReason DIDNT_FIT_THE_FORM = BetaStopReason.of("schema_enforcement_failed");

    /** @param thinkingTokens how long its thinking was: it is read again, and paid for, with every later turn */
    private record Signed(List<BetaContentBlockParam> blocks, int thinkingTokens) implements Message.AsItCame { }

    private final AnthropicClient client;
    private final JsonMapper json;
    private final ClaudeModel model;

    /** @throws IllegalStateException for a model without a price */
    public AnthropicModel(String apiKey, String baseUrl, String model, Duration timeout, JsonMapper json) {
        this.client = AnthropicOkHttpClient.builder().apiKey(apiKey).baseUrl(baseUrl).timeout(timeout).maxRetries(0)
                .logLevel(LogLevel.OFF).build(); // ANTHROPIC_LOG prints the text of errors: it can hold the key
        this.json = json;
        this.model = ClaudeModel.named(model);
    }

    /** Errs high: an estimate for the budget, not a count. The schema is added to Claude's prompt, so it counts too. */
    @Override
    public int estimateInput(ModelRequest request) {
        int schema = request.responseSchema() == null ? 0 : TokenEstimator.estimate(request.responseSchema().toString());
        int thoughtBefore = request.messages().stream().map(Message::asItCame)
                .mapToInt(turn -> turn instanceof Signed signed ? signed.thinkingTokens() : 0).sum();
        return (int) Math.ceil(DENSER * (TokenEstimator.estimate(request) + schema)) + TOKENS_FOR_STRUCTURED_OUTPUT
                + thoughtBefore;
    }

    @Override
    public int mostOutput(ModelRequest request) {
        return request.maxOutputTokens() + model.roomForThinking;
    }

    @Override
    public ModelResponse complete(ModelRequest request) {
        MessageCreateParams params = params(request);
        try {
            return parse(client.beta().messages().create(params), request);
        } catch (AnthropicException | IllegalArgumentException e) { // the last: a key that can't be a header
            throw failure(e);
        }
    }

    // ── Request ──────────────────────────────────────────────────────

    private MessageCreateParams params(ModelRequest request) {
        MessageCreateParams.Builder params = MessageCreateParams.builder().model(model.id)
                .maxTokens(mostOutput(request)); // no temperature: Claude Haiku 5.5 and Sonnet 5.6 refuse one
        BetaOutputConfig.Builder output = BetaOutputConfig.builder();
        if (model.thinks()) {
            params.thinking(BetaThinkingConfigAdaptive.builder().build());
            output.effort(BetaOutputConfig.Effort.LOW);
        } else {
            params.thinking(BetaThinkingConfigDisabled.builder().build());
        }
        List<BetaContentBlockParam> results = new ArrayList<>();
        for (Message message : request.messages()) {
            if (message.role() == Message.Role.TOOL) { // the results of one turn go back together, in one message
                results.add(BetaContentBlockParam.ofToolResult(BetaToolResultBlockParam.builder()
                        .toolUseId(message.toolCallId()).content(message.content()).build()));
                continue;
            }
            addResults(params, results);
            switch (message.role()) {
                case SYSTEM -> params.system(message.content());
                case ASSISTANT -> params.addMessage(BetaMessageParam.ofAssistantOfContentBlockParams(turn(message)));
                default -> params.addUserMessage(message.content());
            }
        }
        addResults(params, results);
        request.tools().forEach(tool -> params.addTool(tool(tool)));
        if (request.responseSchema() != null) {
            output.format(BetaJsonOutputFormat.builder().schema(schema(request.responseSchema())).build());
        }
        if (model.thinks() || request.responseSchema() != null) {
            params.outputConfig(output.build());
        }
        return params.build();
    }

    private static void addResults(MessageCreateParams.Builder params, List<BetaContentBlockParam> results) {
        if (!results.isEmpty()) {
            params.addMessage(BetaMessageParam.ofUserOfContentBlockParams(List.copyOf(results)));
            results.clear();
        }
    }

    /** What the model wrote, and the tools it called. Claude refuses an empty text, also one it wrote itself. */
    private List<BetaContentBlockParam> turn(Message message) {
        if (message.asItCame() instanceof Signed signed) {
            return signed.blocks();
        }
        List<BetaContentBlockParam> turn = new ArrayList<>();
        if (!message.content().isBlank() || !message.hasToolCalls()) {
            turn.add(BetaContentBlockParam.ofText(BetaTextBlockParam.builder()
                    .text(message.content().isBlank() ? "(empty)" : message.content()).build()));
        }
        for (ToolCall call : message.toolCalls()) {
            var input = BetaToolUseBlockParam.Input.builder();
            fields(call.arguments()).forEach((name, value) -> input.putAdditionalProperty(name, JsonValue.from(value)));
            turn.add(BetaContentBlockParam.ofToolUse(BetaToolUseBlockParam.builder().id(call.id()).name(call.name())
                    .input(input.build()).build()));
        }
        return turn;
    }

    private BetaTool tool(ToolDefinition tool) {
        var properties = BetaTool.InputSchema.Properties.builder();
        fields(tool.parameters().path("properties"))
                .forEach((name, value) -> properties.putAdditionalProperty(name, JsonValue.from(value)));
        List<String> required = tool.parameters().path("required").valueStream().map(JsonNode::asString).toList();
        return BetaTool.builder().name(tool.name()).description(tool.description())
                .inputSchema(BetaTool.InputSchema.builder().properties(properties.build()).required(required).build())
                .build();
    }

    private BetaJsonOutputFormat.Schema schema(JsonNode schema) {
        BetaJsonOutputFormat.Schema.Builder out = BetaJsonOutputFormat.Schema.builder();
        fields(asClaudeTakesIt(schema.deepCopy())).forEach((name, value) -> out.putAdditionalProperty(name, JsonValue.from(value)));
        return out.build();
    }

    /**
     * Claude wants {@code additionalProperties: false} on every object, and takes no limits: how many entries and how
     * high a number goes, the code that reads a reply checks anyway. Ollama takes the schema as it is.
     */
    private static JsonNode asClaudeTakesIt(JsonNode node) {
        if (node instanceof ObjectNode object && object.path("type").isString()) {
            object.remove(List.of("maxLength", "maxItems", "minimum", "maximum"));
            if (object.path("type").asString().equals("object")) {
                object.put("additionalProperties", false);
            }
        }
        node.forEach(AnthropicModel::asClaudeTakesIt);
        return node;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> fields(JsonNode object) {
        return object == null ? Map.of() : json.convertValue(object, Map.class);
    }

    // ── Response ─────────────────────────────────────────────────────

    private ModelResponse parse(BetaMessage message, ModelRequest request) {
        StringBuilder content = new StringBuilder();
        List<ToolCall> calls = new ArrayList<>();
        for (BetaContentBlock block : message.content()) {
            block.text().ifPresent(text -> {
                if (model.thinks() && request.responseSchema() != null) {
                    content.setLength(0); // the form is in the last one; before it there can be half a form
                }
                content.append(text.text());
            });
            block.toolUse().ifPresent(call -> {
                JsonNode arguments = json.valueToTree(call.input(Map.class));
                calls.add(new ToolCall(call.id(), call.name(), arguments, arguments.toString()));
            });
        }
        var used = message.usage();
        long cached = used.cacheReadInputTokens().orElse(0L);
        long input = used.inputTokens() + cached + used.cacheCreationInputTokens().orElse(0L);
        FinishReason finish = finish(message.stopReason().orElse(null));
        if (!model.thinks()) {
            return new ModelResponse(model.id, content.toString(), calls, finish,
                    new Usage((int) input, (int) used.outputTokens(), (int) cached), 0, -1, 0);
        }
        int thought = used.outputTokensDetails().map(details -> (int) details.thinkingTokens()).orElse(0);
        if (used.outputTokens() - thought > request.maxOutputTokens()) { // it has used the room for thinking to go on talking
            finish = FinishReason.LENGTH;
        }
        return new ModelResponse(model.id, content.toString(), calls, finish,
                new Usage((int) input, (int) used.outputTokens(), (int) cached, thought), 0, -1, 0,
                finish != FinishReason.TOOL_CALLS ? null // no other turn goes back, and half a thought has no signature
                        : new Signed(message.content().stream().map(BetaContentBlock::toParam).toList(), thought));
    }

    /** Whatever else ended the reply, such as a refusal or a pause, left it unfinished: that is no answer of the model's. */
    private static FinishReason finish(BetaStopReason reason) {
        if (BetaStopReason.END_TURN.equals(reason) || BetaStopReason.STOP_SEQUENCE.equals(reason)) {
            return FinishReason.STOP;
        } else if (BetaStopReason.TOOL_USE.equals(reason)) {
            return FinishReason.TOOL_CALLS;
        } else if (BetaStopReason.MAX_TOKENS.equals(reason) || BetaStopReason.MODEL_CONTEXT_WINDOW_EXCEEDED.equals(reason)) {
            return FinishReason.LENGTH;
        } else if (DIDNT_FIT_THE_FORM.equals(reason)) { // rare, and the same request may well succeed, says the documentation
            throw new ModelException(Kind.RETRYABLE, "Claude's reply didn't fit the form", null);
        }
        throw new ModelException(Kind.REJECTED, BetaStopReason.REFUSAL.equals(reason) ? "Claude refused to answer"
                : "Claude stopped before its reply was finished", null);
    }

    /**
     * Anything that isn't Claude's answer is an outage, unless the caller gave up or Claude refused the request. The
     * message goes into the log and the trace, so it says what kind of failure it was and quotes nothing: an answer may
     * repeat the prompt, or the key. Nor is the exception kept as the cause: a printed stack trace has its text.
     */
    private static ModelException failure(RuntimeException e) {
        if (Thread.currentThread().isInterrupted()) {
            return new ModelException(Kind.CANCELLED, "interrupted while waiting for Claude", null);
        }
        if (e instanceof IllegalArgumentException) { // a key that can't be a header, say: no try will get further
            return new ModelException(Kind.REJECTED, "Claude: the request can't be sent: "
                    + e.getClass().getSimpleName() + ". Does the key hold a character that a header can't, such as a "
                    + "line break?", null);
        }
        if (!(e instanceof AnthropicServiceException answered)) {
            Throwable reason = e.getCause() != null ? e.getCause() : e;
            return new ModelException(Kind.RETRYABLE, "no answer from Claude: " + reason.getClass().getSimpleName(),
                    null);
        }
        boolean refused = answered.statusCode() < 500 && answered.statusCode() != 429
                && answered.type().filter(TRANSIENT::contains).isEmpty();
        return new ModelException(refused ? Kind.REJECTED : Kind.RETRYABLE, "Claude returned " + answered.statusCode()
                + answered.type().map(type -> " " + type.value()).orElse(""), null);
    }

    @Override
    public String dollars() {
        return "billed";
    }

    @Override
    public String model() {
        return model.id;
    }
}
