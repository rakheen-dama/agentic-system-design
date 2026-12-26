package com.agenticsystemdesign.llmfundamentals.gateway;

import com.agenticsystemdesign.llmfundamentals.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelResponse.Timings;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelResponse.Usage;
import com.agenticsystemdesign.llmfundamentals.tokens.TokenEstimator;
import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.core.LogLevel;
import com.anthropic.core.http.StreamResponse;
import com.anthropic.errors.AnthropicException;
import com.anthropic.errors.AnthropicInvalidDataException;
import com.anthropic.errors.AnthropicIoException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.helpers.MessageAccumulator;
import com.anthropic.models.ErrorType;
import com.anthropic.models.messages.CacheControlEphemeral;
import com.anthropic.models.messages.JsonOutputFormat;
import com.anthropic.models.messages.MessageCountTokensParams;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.OutputConfig;
import com.anthropic.models.messages.RawMessageStreamEvent;
import com.anthropic.models.messages.StopReason;
import com.anthropic.models.messages.TextBlockParam;
import com.anthropic.models.messages.ThinkingConfigAdaptive;
import com.anthropic.models.messages.ThinkingConfigDisabled;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import tools.jackson.databind.json.JsonMapper;

/**
 * Claude through the official Java SDK. Opt in with {@code agent.model.provider=anthropic} and an
 * {@code ANTHROPIC_API_KEY}; every run stays under {@code agent.budget-usd}.
 *
 * <p>What it shows that Ollama can't: the provider reports prompt-cache reads and writes in its usage, so the
 * prompt-caching lesson has real cached-token numbers. The system message carries the cache breakpoint, which
 * is why the prompt assembler puts everything stable there and everything that changes after it.
 *
 * <p>Differences from the Ollama adapter, each because of the model: Claude Haiku 5.5 rejects non-default
 * sampling settings, so temperature and friends are not sent; there are no logprobs; the reasoning text
 * is a summary and the API doesn't split reasoning from answer tokens, so reasoning tokens are estimated.
 * The SDK's own retries are off ({@code maxRetries(0)}): retrying is the gateway's job, once, for every
 * provider.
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

    /** Reads ANTHROPIC_API_KEY (or other SDK credentials) from the environment. */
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
    public ModelResponse complete(ModelRequest request, StreamListener listener) {
        MessageCreateParams params = params(request);
        try {
            return stream(request, params, listener);
        } catch (AnthropicException | IllegalArgumentException e) { // the last: a key that can't be a header
            throw failure(e);
        }
    }

    private ModelResponse stream(ModelRequest request, MessageCreateParams params, StreamListener listener) {
        long start = System.nanoTime();
        long firstToken = -1;
        long firstContent = -1;
        StringBuilder content = new StringBuilder();
        StringBuilder reasoning = new StringBuilder();
        MessageAccumulator accumulator = MessageAccumulator.create();
        try (StreamResponse<RawMessageStreamEvent> stream = client.messages().createStreaming(params)) {
            for (RawMessageStreamEvent event : (Iterable<RawMessageStreamEvent>) stream.stream()::iterator) {
                accumulator.accumulate(event);
                var delta = event.contentBlockDelta().map(d -> d.delta());
                if (delta.isEmpty()) {
                    continue;
                }
                long now = elapsedMs(start);
                var text = delta.get().text();
                var thinking = delta.get().thinking();
                if (thinking.isPresent()) {
                    firstToken = firstToken < 0 ? now : firstToken;
                    reasoning.append(thinking.get().thinking());
                    listener.onDelta(DeltaKind.REASONING, thinking.get().thinking());
                }
                if (text.isPresent()) {
                    firstToken = firstToken < 0 ? now : firstToken;
                    firstContent = firstContent < 0 ? now : firstContent;
                    content.append(text.get().text());
                    listener.onDelta(DeltaKind.CONTENT, text.get().text());
                }
            }
        }

        var message = whole(accumulator);
        var u = message.usage();
        int cacheRead = u.cacheReadInputTokens().map(Long::intValue).orElse(0);
        int cacheWrite = u.cacheCreationInputTokens().map(Long::intValue).orElse(0);
        int input = (int) u.inputTokens() + cacheRead + cacheWrite;
        int output = (int) u.outputTokens();
        int reasoningTokens = request.think()
                ? Math.max(0, output - TokenEstimator.estimate(content.toString(), charsPerToken())) : 0;
        boolean hitLength = message.stopReason().map(StopReason.MAX_TOKENS::equals).orElse(false);
        return new ModelResponse("anthropic", model, content.toString(), reasoning.toString(),
                FinishReason.of(hitLength, content.toString(), reasoning.toString()),
                new Usage(input, output, cacheRead, cacheWrite, reasoningTokens),
                new Timings(-1, -1, -1, firstToken, firstContent, elapsedMs(start)), List.of(), 0);
    }

    MessageCreateParams params(ModelRequest request) {
        List<TextBlockParam> system = new ArrayList<>();
        MessageCreateParams.Builder b = MessageCreateParams.builder()
                .model(model)
                .maxTokens(request.maxOutputTokens());
        for (Message m : request.messages()) {
            switch (m.role()) {
                case SYSTEM -> system.add(TextBlockParam.builder().text(m.content()).build());
                case USER -> b.addUserMessage(m.content());
                case ASSISTANT -> b.addAssistantMessage(m.content());
            }
        }
        if (!system.isEmpty()) {
            // Cache breakpoint on the last system block: everything up to here is the reusable prefix.
            int last = system.size() - 1;
            system.set(last, system.get(last).toBuilder().cacheControl(CacheControlEphemeral.builder().build())
                    .build());
            b.systemOfTextBlockParams(system);
        }
        if (request.think()) {
            b.thinking(ThinkingConfigAdaptive.builder().display(ThinkingConfigAdaptive.Display.SUMMARIZED).build());
        } else {
            b.thinking(ThinkingConfigDisabled.builder().build());
        }
        if (request.responseSchema() != null) {
            JsonOutputFormat.Schema.Builder schema = JsonOutputFormat.Schema.builder();
            @SuppressWarnings("unchecked")
            Map<String, Object> fields = json.convertValue(request.responseSchema(), Map.class);
            fields.forEach((k, v) -> schema.putAdditionalProperty(k, JsonValue.from(v)));
            b.outputConfig(OutputConfig.builder().format(JsonOutputFormat.builder().schema(schema.build()).build())
                    .build());
        }
        return b.build();
    }

    /** Claude's exact count, from the free count_tokens endpoint. */
    @Override
    public int countTokens(String text) {
        try {
            return (int) client.messages().countTokens(MessageCountTokensParams.builder()
                    .model(model).addUserMessage(text).build()).inputTokens();
        } catch (AnthropicException | IllegalArgumentException e) {
            throw failure(e);
        }
    }

    /** A stream without {@code message_stop} is no answer, though its status was 200. */
    private static com.anthropic.models.messages.Message whole(MessageAccumulator accumulator) {
        try {
            return accumulator.message();
        } catch (IllegalStateException e) {
            throw ModelException.network("no answer from Anthropic: its stream ended too early", null);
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
            // An error event in the middle of a stream arrives as SseException with the stream's status, 200:
            // classify by the error's type, so "overloaded" is retried wherever it shows up.
            boolean transientType = answered.type().map(TRANSIENT::contains).orElse(false);
            return new ModelException(status, transientType || status == 429 || status >= 500, retryAfter(answered),
                    "Anthropic returned " + status + answered.type().map(t -> " " + t.value()).orElse(""), null);
        }
        if (e instanceof AnthropicIoException || e instanceof AnthropicInvalidDataException) {
            Throwable reason = e.getCause() != null ? e.getCause() : e;
            return ModelException.network("no answer from Anthropic: " + reason.getClass().getSimpleName(), null);
        }
        return new ModelException(-1, false, null, "the request to Anthropic can't be sent ("
                + e.getClass().getSimpleName() + "): is there a key, and does it hold a character that a header can't, "
                + "such as a line break?", null);
    }

    /** The provider's Retry-After header in seconds, if it sent one. */
    private static Duration retryAfter(AnthropicServiceException e) {
        return e.headers().values("retry-after").stream().findFirst().map(v -> {
            try {
                return Duration.ofSeconds(Long.parseLong(v.trim()));
            } catch (NumberFormatException nfe) {
                return null;
            }
        }).orElse(null);
    }

    private static long elapsedMs(long startNanos) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
    }

    /**
     * Letters per token for Claude Haiku 5.5's tokenizer, which is denser than qwen's: with count_tokens
     * (README), 2.5 keeps the estimate at or above the real count on every text measured, English, Spanish and
     * order facts. Qwen's 4.0 would undercount Claude, and the budget's worst case would not be a worst case.
     */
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
