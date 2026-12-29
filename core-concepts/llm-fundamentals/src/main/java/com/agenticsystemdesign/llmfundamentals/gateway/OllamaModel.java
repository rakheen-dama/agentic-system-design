package com.agenticsystemdesign.llmfundamentals.gateway;

import com.agenticsystemdesign.llmfundamentals.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelResponse.Timings;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelResponse.TokenLogprob;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelResponse.Usage;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A local model through Ollama's REST API ({@code POST /api/chat}).
 *
 * <p>It always streams, even when the caller wants one finished response: the stream is how we see the time
 * to the first token, and which tokens were reasoning and which were the answer. It always asks for logprobs
 * too, because the logprob entries list every generated token; chunks don't map one-to-one to tokens.
 *
 * <p>Ollama reports prefill ({@code prompt_eval_duration}) and decode ({@code eval_duration}) separately, which
 * is most of the lesson's latency story in two numbers, and how much of the prompt its prefix cache supplied
 * ({@code prompt_eval_cached_count}).
 */
public class OllamaModel implements ModelAdapter {

    private static final MediaType JSON = MediaType.APPLICATION_JSON;

    private static final Object END = new Object();

    private final RestClient http;
    private final JsonMapper json;
    private final String baseUrl;
    private final String model;
    private final int numCtx;
    private final Duration idleTimeout;

    /**
     * @param idleTimeout     the longest the stream may go quiet: reset by every chunk, so a long healthy answer is
     *                        fine and a stalled one fails
     * @param responseTimeout a deadline for the whole call. The JDK client's timeout is this kind: one deadline for
     *                        the response, not reset by reads, so it can't be the idle timeout (see OllamaModelTest)
     */
    public OllamaModel(RestClient.Builder builder, JsonMapper json, String baseUrl, String model, int numCtx,
                       Duration connectTimeout, Duration idleTimeout, Duration responseTimeout) {
        HttpClient client = HttpClient.newBuilder().connectTimeout(connectTimeout).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(responseTimeout);
        // No password: it is never sent, and errors quote the URL.
        this.baseUrl = baseUrl.replaceFirst("^(\\w+://)[^/?#]*@", "$1");
        if (this.baseUrl.contains("@")) { // a password with a / in it, or a path? Nobody can tell, so it isn't quoted
            throw new IllegalArgumentException("Ollama's URL has an @ behind its host, or no http:// in front. "
                    + "Leave out a user name and password: they are never sent.");
        }
        this.http = builder.baseUrl(this.baseUrl).requestFactory(factory).build();
        this.json = json;
        this.model = model;
        this.numCtx = numCtx;
        this.idleTimeout = idleTimeout;
    }

    @Override
    public ModelResponse complete(ModelRequest request, StreamListener listener) {
        Map<String, Object> body = chatBody(request);
        long start = System.nanoTime();
        try {
            return http.post().uri("/api/chat").contentType(JSON).body(body).exchange((req, res) -> {
                if (res.getStatusCode().isError()) {
                    String text = new String(res.getBody().readAllBytes(), StandardCharsets.UTF_8);
                    throw ModelException.forStatus(res.getStatusCode().value(), retryAfter(res.getHeaders()),
                            "Ollama returned " + res.getStatusCode().value() + ": " + text);
                }
                return readStream(res.getBody(), request, listener, start);
            });
        } catch (ResourceAccessException e) {
            throw ModelException.network("Ollama is not reachable at " + baseUrl + " (is `ollama serve` running?)",
                    e);
        }
    }

    Map<String, Object> chatBody(ModelRequest request) {
        Map<String, Object> options = new LinkedHashMap<>();
        options.put("num_ctx", numCtx);
        options.put("num_predict", request.maxOutputTokens());
        var s = request.sampling();
        if (s.temperature() != null) {
            options.put("temperature", s.temperature());
        }
        if (s.topP() != null) {
            options.put("top_p", s.topP());
        }
        if (s.topK() != null) {
            options.put("top_k", s.topK());
        }
        if (s.seed() != null) {
            options.put("seed", s.seed());
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("stream", true);
        body.put("think", request.think());
        body.put("messages", request.messages().stream()
                .map(m -> Map.of("role", m.role().name().toLowerCase(Locale.ROOT), "content", m.content()))
                .toList());
        body.put("options", options);
        if (request.responseSchema() != null) {
            body.put("format", request.responseSchema()); // constrained decoding against this JSON schema
        }
        body.put("logprobs", true);
        if (request.topLogprobs() != null) {
            body.put("top_logprobs", request.topLogprobs());
        }
        return body;
    }

    private ModelResponse readStream(InputStream in, ModelRequest request, StreamListener listener, long start)
            throws IOException {
        StringBuilder content = new StringBuilder();
        StringBuilder reasoning = new StringBuilder();
        List<TokenLogprob> contentLogprobs = new ArrayList<>();
        int contentTokens = 0;
        long firstToken = -1;
        long firstContent = -1;
        JsonNode last = null;

        // A reader thread hands lines over; this thread waits at most idleTimeout for each one.
        BlockingQueue<Object> lines = new LinkedBlockingQueue<>();
        Thread reader = Thread.ofVirtual().name("ollama-stream").start(() -> {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                for (String l = r.readLine(); l != null; l = r.readLine()) {
                    lines.add(l);
                }
                lines.add(END);
            } catch (IOException e) {
                lines.add(e);
            }
        });
        try {
            for (Object item = nextLine(lines); item != END; item = nextLine(lines)) {
                String line = (String) item;
                if (line.isBlank()) {
                    continue;
                }
            JsonNode chunk = json.readTree(line);
            if (chunk.has("error")) {
                throw ModelException.forStatus(500, null, "Ollama stream error: " + chunk.get("error").asString());
            }
            String thinking = chunk.path("message").path("thinking").asString("");
            String text = chunk.path("message").path("content").asString("");
            List<TokenLogprob> lps = logprobs(chunk.path("logprobs"));
            long now = elapsedMs(start);
            if (!thinking.isEmpty()) {
                firstToken = firstToken < 0 ? now : firstToken;
                reasoning.append(thinking);
                listener.onDelta(DeltaKind.REASONING, thinking);
            }
            if (!text.isEmpty()) {
                firstToken = firstToken < 0 ? now : firstToken;
                firstContent = firstContent < 0 ? now : firstContent;
                content.append(text);
                contentTokens += Math.max(1, lps.size());
                contentLogprobs.addAll(lps);
                listener.onDelta(DeltaKind.CONTENT, text);
            }
            if (chunk.path("done").asBoolean(false)) {
                last = chunk;
            }
            }
        } finally {
            reader.interrupt(); // when we stop early, the response is closed and the reader's read fails
        }
        if (last == null) {
            throw ModelException.network("Ollama stream ended without a final chunk", null);
        }

        int input = last.path("prompt_eval_count").asInt(0);
        // How many prompt tokens came from the runner's prefix cache instead of being prefilled again.
        int cached = last.path("prompt_eval_cached_count").asInt(0);
        int output = last.path("eval_count").asInt(0);
        // Everything generated that wasn't the answer was reasoning (including the think markers).
        int reasoningTokens = reasoning.isEmpty() ? 0 : Math.max(0, output - contentTokens);
        boolean hitLength = "length".equals(last.path("done_reason").asString(""));
        Timings timings = new Timings(
                nanosToMs(last.path("load_duration").asLong(-1)),
                nanosToMs(last.path("prompt_eval_duration").asLong(-1)),
                nanosToMs(last.path("eval_duration").asLong(-1)),
                firstToken, firstContent, elapsedMs(start));
        return new ModelResponse("ollama", model, content.toString(), reasoning.toString(),
                FinishReason.of(hitLength, content.toString(), reasoning.toString()),
                new Usage(input, output, cached, 0, reasoningTokens), timings,
                request.topLogprobs() == null ? List.of() : contentLogprobs, 0);
    }

    private Object nextLine(BlockingQueue<Object> lines) {
        try {
            Object item = lines.poll(idleTimeout.toMillis(), TimeUnit.MILLISECONDS);
            if (item == null) {
                throw ModelException.network("Ollama went quiet for " + idleTimeout.toSeconds() + " s mid-stream",
                        null);
            }
            if (item instanceof IOException e) {
                throw ModelException.network("Ollama's stream broke: " + e.getMessage(), e);
            }
            return item;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw ModelException.network("interrupted while reading Ollama's stream", e);
        }
    }

    private static List<TokenLogprob> logprobs(JsonNode array) {
        if (!array.isArray()) {
            return List.of();
        }
        List<TokenLogprob> out = new ArrayList<>();
        for (JsonNode lp : array) {
            List<TokenLogprob> top = new ArrayList<>();
            for (JsonNode alt : lp.path("top_logprobs")) {
                top.add(new TokenLogprob(alt.path("token").asString(""), alt.path("logprob").asDouble(), List.of()));
            }
            out.add(new TokenLogprob(lp.path("token").asString(""), lp.path("logprob").asDouble(), top));
        }
        return out;
    }

    /**
     * The model's own token count: send the text raw (no chat template) and read how many tokens the prompt
     * took. {@code num_predict} must be at least 1: with 0, Ollama 0.40 on the MLX runner generates without
     * a limit instead of generating nothing.
     */
    @Override
    public int countTokens(String text) {
        Map<String, Object> body = Map.of("model", model, "prompt", text, "raw", true, "stream", false,
                "options", Map.of("num_predict", 1, "num_ctx", numCtx));
        try {
            JsonNode res = http.post().uri("/api/generate").contentType(JSON).body(body).retrieve()
                    .body(JsonNode.class);
            return res == null ? 0 : res.path("prompt_eval_count").asInt(0);
        } catch (ResourceAccessException e) {
            throw ModelException.network("Ollama is not reachable at " + baseUrl, e);
        }
    }

    private static Duration retryAfter(HttpHeaders headers) {
        String value = headers.getFirst(HttpHeaders.RETRY_AFTER);
        if (value == null) {
            return null;
        }
        try {
            return Duration.ofSeconds(Long.parseLong(value.trim()));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static long elapsedMs(long startNanos) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
    }

    private static long nanosToMs(long nanos) {
        return nanos < 0 ? -1 : TimeUnit.NANOSECONDS.toMillis(nanos);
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
