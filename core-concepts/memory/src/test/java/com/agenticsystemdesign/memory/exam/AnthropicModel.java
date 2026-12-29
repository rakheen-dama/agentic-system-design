package com.agenticsystemdesign.memory.exam;

import com.agenticsystemdesign.memory.gateway.Message;
import com.agenticsystemdesign.memory.gateway.ModelAdapter;
import com.agenticsystemdesign.memory.gateway.ModelException;
import com.agenticsystemdesign.memory.gateway.ModelException.Kind;
import com.agenticsystemdesign.memory.gateway.ModelRequest;
import com.agenticsystemdesign.memory.gateway.ModelResponse;
import com.agenticsystemdesign.memory.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.memory.gateway.ModelResponse.Usage;
import com.agenticsystemdesign.memory.gateway.TokenEstimator;
import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.core.LogLevel;
import com.anthropic.errors.AnthropicException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.models.ErrorType;
import com.anthropic.models.beta.messages.BetaContentBlock;
import com.anthropic.models.beta.messages.BetaJsonOutputFormat;
import com.anthropic.models.beta.messages.BetaMessage;
import com.anthropic.models.beta.messages.BetaOutputConfig;
import com.anthropic.models.beta.messages.BetaStopReason;
import com.anthropic.models.beta.messages.BetaThinkingConfigDisabled;
import com.anthropic.models.beta.messages.MessageCreateParams;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Claude through the official Java SDK, for the exam only, and for real money. Text or JSON of a given schema, without
 * thinking, so that it compares like for like with the local model. The SDK's own retries are off: {@link ModelGateway}
 * retries, and pays for every try. It sets no cache breakpoints, so there are no cache writes to price.
 */
final class AnthropicModel implements ModelAdapter {

    private static final Set<ErrorType> TRANSIENT = Set.of(ErrorType.RATE_LIMIT_ERROR, ErrorType.OVERLOADED_ERROR,
            ErrorType.API_ERROR, ErrorType.TIMEOUT_ERROR);

    /** Claude's tokenizer gives about 2.5 letters a token (measured in llm-fundamentals); the estimator counts on 4. */
    private static final double DENSER = 1.6;

    private final AnthropicClient client;
    private final String model;
    private final JsonMapper json;

    AnthropicModel(String apiKey, String baseUrl, String model, Duration timeout,
                          JsonMapper json) {
        this.client = AnthropicOkHttpClient.builder().apiKey(apiKey).baseUrl(baseUrl).timeout(timeout).maxRetries(0)
                .logLevel(LogLevel.OFF) // ANTHROPIC_LOG would print requests and errors past our own exceptions
                .build();
        this.model = model;
        this.json = json;
    }

    /** Errs high: an estimate for the budget, not a count. */
    @Override
    public int estimateInput(ModelRequest request) {
        return (int) Math.ceil(DENSER * TokenEstimator.estimate(request));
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

    private MessageCreateParams params(ModelRequest request) {
        MessageCreateParams.Builder params = MessageCreateParams.builder().model(model)
                .maxTokens(request.maxOutputTokens()) // no temperature: Claude Haiku 5.5 refuses one
                .thinking(BetaThinkingConfigDisabled.builder().build());
        for (Message message : request.messages()) {
            switch (message.role()) {
                case SYSTEM -> params.system(message.content());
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
        for (Map.Entry<String, JsonNode> field : strict(schema.deepCopy()).properties()) {
            out.putAdditionalProperty(field.getKey(),
                    JsonValue.from(json.convertValue(field.getValue(), Object.class)));
        }
        return out.build();
    }

    /**
     * Claude wants {@code additionalProperties: false} on every object of a schema, and takes no {@code maxItems}.
     * Ollama needs neither.
     */
    private static JsonNode strict(JsonNode node) {
        if (node instanceof ObjectNode object) {
            object.remove("maxItems");
            if (object.path("type").asString("").equals("object")) {
                object.put("additionalProperties", false);
            }
        }
        node.forEach(AnthropicModel::strict);
        return node;
    }

    private ModelResponse parse(BetaMessage message) {
        StringBuilder content = new StringBuilder();
        for (BetaContentBlock block : message.content()) {
            block.text().ifPresent(text -> content.append(text.text()));
        }
        var used = message.usage();
        long cached = used.cacheReadInputTokens().orElse(0L);
        long input = used.inputTokens() + cached + used.cacheCreationInputTokens().orElse(0L);
        BetaStopReason stopped = message.stopReason().orElse(null);
        FinishReason finish = BetaStopReason.END_TURN.equals(stopped) ? FinishReason.STOP
                : BetaStopReason.MAX_TOKENS.equals(stopped) ? FinishReason.LENGTH : FinishReason.OTHER;
        return new ModelResponse(model, content.toString(), finish,
                new Usage((int) input, (int) used.outputTokens(), (int) cached), 0, 0);
    }

    /**
     * Anything that isn't Claude's answer is an outage, unless the caller gave up or Claude refused the request. The
     * message goes into the log and the trace, so it says what kind of failure it was and quotes nothing: an answer may
     * repeat the prompt, or the key. Nor is the exception kept as the cause: Gradle prints its text, and OkHttp puts a key
     * that can't be a header into it.
     */
    private static ModelException failure(RuntimeException e) {
        if (Thread.currentThread().isInterrupted()) {
            return new ModelException(Kind.CANCELLED, "interrupted while waiting for Claude", null);
        }
        if (e instanceof IllegalArgumentException) { // a key that can't be a header, say: no try will get further
            return new ModelException(Kind.REJECTED, "Claude: the request can't be sent: "
                    + e.getClass().getSimpleName(), null);
        }
        if (!(e instanceof AnthropicServiceException answered)) {
            Throwable reason = e.getCause() != null ? e.getCause() : e;
            return new ModelException(Kind.RETRYABLE, "no answer from Claude: " + reason.getClass().getSimpleName(), null);
        }
        // 408, 409 and 429 are what the SDK would try again, too.
        boolean refused = answered.statusCode() < 500 && !Set.of(408, 409, 429).contains(answered.statusCode())
                && answered.type().filter(TRANSIENT::contains).isEmpty();
        return new ModelException(refused ? Kind.REJECTED : Kind.RETRYABLE, "Claude returned " + answered.statusCode()
                + answered.type().map(type -> " " + type.value()).orElse(""), null);
    }

    @Override
    public String model() {
        return model;
    }
}
