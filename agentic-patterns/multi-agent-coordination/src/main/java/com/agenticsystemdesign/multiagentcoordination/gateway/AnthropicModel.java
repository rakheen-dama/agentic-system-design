package com.agenticsystemdesign.multiagentcoordination.gateway;

import com.agenticsystemdesign.multiagentcoordination.gateway.ModelException.Kind;
import com.agenticsystemdesign.multiagentcoordination.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.multiagentcoordination.gateway.ModelResponse.Usage;
import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.core.LogLevel;
import com.anthropic.errors.AnthropicException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.models.ErrorType;
import com.anthropic.models.beta.messages.BetaJsonOutputFormat;
import com.anthropic.models.beta.messages.BetaMessage;
import com.anthropic.models.beta.messages.BetaOutputConfig;
import com.anthropic.models.beta.messages.BetaStopReason;
import com.anthropic.models.beta.messages.BetaThinkingConfigDisabled;
import com.anthropic.models.beta.messages.MessageCreateParams;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Claude through the official Java SDK: opt-in, and real money. Without thinking, so that it compares like for like with
 * the local model. The SDK's own retries are off: {@link ModelGateway} retries, and pays for
 * every try. It sets no cache breakpoints, so there are no cache writes to price.
 */
public class AnthropicModel implements ModelAdapter {

    private static final Set<ErrorType> TRANSIENT = Set.of(ErrorType.RATE_LIMIT_ERROR, ErrorType.OVERLOADED_ERROR,
            ErrorType.API_ERROR, ErrorType.TIMEOUT_ERROR);

    /** Claude's tokenizer gives about 2.5 letters a token (measured in llm-fundamentals); the estimator counts on 4. */
    private static final double DENSER = 1.6;
    private static final int TOKENS_FOR_STRUCTURED_OUTPUT = 300;

    private final AnthropicClient client;
    private final JsonMapper json;
    private final String model;

    public AnthropicModel(String apiKey, String baseUrl, String model, Duration timeout, JsonMapper json) {
        this.client = AnthropicOkHttpClient.builder().apiKey(apiKey).baseUrl(baseUrl).timeout(timeout).maxRetries(0)
                .logLevel(LogLevel.OFF).build(); // ANTHROPIC_LOG prints the text of errors: it can hold the key
        this.json = json;
        this.model = model;
    }

    /** Errs high: an estimate for the budget, not a count. The schema is added to Claude's prompt, so it counts too. */
    @Override
    public int estimateInput(ModelRequest request) {
        int schema = request.responseSchema() == null ? 0 : TokenEstimator.estimate(request.responseSchema().toString());
        return (int) Math.ceil(DENSER * (TokenEstimator.estimate(request) + schema)) + TOKENS_FOR_STRUCTURED_OUTPUT;
    }

    @Override
    public ModelResponse complete(ModelRequest request) {
        MessageCreateParams params = params(request);
        try {
            return parse(client.beta().messages().create(params));
        } catch (AnthropicException | IllegalArgumentException e) { // the last: a key that can't be a header
            throw failure(e);
        }
    }

    // ── Request ──────────────────────────────────────────────────────

    private MessageCreateParams params(ModelRequest request) {
        MessageCreateParams.Builder params = MessageCreateParams.builder().model(model)
                .maxTokens(request.maxOutputTokens()) // no temperature: Claude Haiku 5.5 refuses one
                .thinking(BetaThinkingConfigDisabled.builder().build());
        for (Message message : request.messages()) {
            switch (message.role()) {
                case SYSTEM -> params.system(message.content());
                case ASSISTANT -> params.addAssistantMessage(message.content());
                case USER -> params.addUserMessage(message.content());
            }
        }
        if (request.responseSchema() != null) {
            params.outputConfig(BetaOutputConfig.builder().format(BetaJsonOutputFormat.builder()
                    .schema(schema(request.responseSchema())).build()).build());
        }
        return params.build();
    }

    private BetaJsonOutputFormat.Schema schema(JsonNode schema) {
        BetaJsonOutputFormat.Schema.Builder out = BetaJsonOutputFormat.Schema.builder();
        for (Map.Entry<String, JsonNode> field : asClaudeTakesIt(schema.deepCopy()).properties()) {
            out.putAdditionalProperty(field.getKey(), JsonValue.from(json.convertValue(field.getValue(), Object.class)));
        }
        return out.build();
    }

    /**
     * Claude wants {@code additionalProperties: false} on every object, and takes no lengths: {@code maxLength} and
     * {@code maxItems} go, and the code that reads a reply cuts it instead. Ollama takes the schema as it is.
     */
    private static JsonNode asClaudeTakesIt(JsonNode node) {
        if (node instanceof ObjectNode object && object.path("type").isString()) {
            object.remove(List.of("maxLength", "maxItems"));
            if (object.path("type").asString().equals("object")) {
                object.put("additionalProperties", false);
            }
        }
        node.forEach(AnthropicModel::asClaudeTakesIt);
        return node;
    }

    // ── Response ─────────────────────────────────────────────────────

    private ModelResponse parse(BetaMessage message) {
        StringBuilder content = new StringBuilder();
        message.content().forEach(block -> block.text().ifPresent(text -> content.append(text.text())));
        var used = message.usage();
        long cached = used.cacheReadInputTokens().orElse(0L);
        long input = used.inputTokens() + cached + used.cacheCreationInputTokens().orElse(0L);
        return new ModelResponse(model, content.toString(), finish(message.stopReason().orElse(null)),
                new Usage((int) input, (int) used.outputTokens(), (int) cached), 0, -1, 0);
    }

    /** Whatever else ended the reply, such as a refusal or a pause, left it unfinished: that is no answer of the model's. */
    private static FinishReason finish(BetaStopReason reason) {
        if (BetaStopReason.END_TURN.equals(reason) || BetaStopReason.STOP_SEQUENCE.equals(reason)) {
            return FinishReason.STOP;
        } else if (BetaStopReason.MAX_TOKENS.equals(reason) || BetaStopReason.MODEL_CONTEXT_WINDOW_EXCEEDED.equals(reason)) {
            return FinishReason.LENGTH;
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
        return model;
    }
}
