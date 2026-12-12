package com.agenticsystemdesign.agentsandharnesses.gateway;

import com.agenticsystemdesign.agentsandharnesses.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.agentsandharnesses.gateway.ModelResponse.Usage;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A model that answers from a script, so the smoke tests (and CI) never call a real model. A test queues replies
 * and tool calls in order; when the queue is empty the fallback answers. Every request is kept for assertions.
 *
 * <p>It imitates a provider's prefix cache: the cached part of a request is the tool list plus the run of leading
 * messages identical to the previous request's. That is enough to smoke-test "keep the prefix stable".
 */
public class ScriptedModel implements ModelAdapter {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final AtomicInteger CALL_IDS = new AtomicInteger();

    private final Deque<Function<ModelRequest, ModelResponse>> script = new ConcurrentLinkedDeque<>();
    private final List<ModelRequest> received = new CopyOnWriteArrayList<>();
    private volatile Function<ModelRequest, ModelResponse> fallback = request -> reply("(scripted reply)");
    private volatile ModelRequest previous;
    private volatile double inputScale = 1.0;
    private final int contextWindow;

    public ScriptedModel(int contextWindow) {
        this.contextWindow = contextWindow;
    }

    public ScriptedModel enqueue(ModelResponse response) {
        script.add(request -> response);
        return this;
    }

    public ScriptedModel enqueue(Function<ModelRequest, ModelResponse> step) {
        script.add(step);
        return this;
    }

    /** One assistant turn asking for one or more tools, each as (name, arguments JSON). Broken JSON on purpose is fine. */
    public ScriptedModel enqueueCalls(String... nameThenArgs) {
        ToolCall[] calls = new ToolCall[nameThenArgs.length / 2];
        for (int i = 0; i < calls.length; i++) {
            calls[i] = call(nameThenArgs[2 * i], nameThenArgs[2 * i + 1]);
        }
        return enqueue(toolCalls(calls));
    }

    public ScriptedModel enqueueReply(String content) {
        return enqueue(reply(content));
    }

    public ScriptedModel respondWith(Function<ModelRequest, ModelResponse> responder) {
        this.fallback = responder;
        return this;
    }

    /**
     * Report input (and cached) tokens as this share of the estimate, like a real tokenizer that counts fewer
     * tokens than the harness's deliberately high estimate (qwen3.5:4b: about 0.65 on this module's prompts).
     */
    public ScriptedModel reportInputAs(double scale) {
        this.inputScale = scale;
        return this;
    }

    public List<ModelRequest> received() {
        return List.copyOf(received);
    }

    public int remaining() {
        return script.size();
    }

    public void reset() {
        script.clear();
        received.clear();
        previous = null;
        inputScale = 1.0;
        fallback = request -> reply("(scripted reply)");
    }

    public static ToolCall call(String name, String argumentsJson) {
        JsonNode args;
        try {
            args = JSON.readTree(argumentsJson);
        } catch (RuntimeException e) {
            args = null;
        }
        return new ToolCall("call_" + CALL_IDS.incrementAndGet(), name, args, argumentsJson);
    }

    @Override
    public ModelResponse complete(ModelRequest request) {
        received.add(request);
        var step = script.poll();
        ModelResponse response = (step != null ? step : fallback).apply(request);
        int input = TokenEstimator.estimate(request.messages(), charsPerToken())
                + TokenEstimator.estimateTools(request.tools(), charsPerToken());
        int cached = cachedPrefix(previous, request);
        previous = request;
        return new ModelResponse(response.provider(), response.model(), response.content(), response.reasoning(),
                response.toolCalls(), response.finishReason(),
                new Usage((int) (input * inputScale), response.usage().outputTokens(), (int) (cached * inputScale), 0),
                response.totalMs(), 0);
    }

    /** Tokens of the tool list and the leading messages this request shares with the last one. */
    static int cachedPrefix(ModelRequest before, ModelRequest now) {
        if (before == null || !before.tools().equals(now.tools())) {
            return 0;
        }
        double cpt = TokenEstimator.DEFAULT_CHARS_PER_TOKEN;
        int cached = TokenEstimator.estimateTools(now.tools(), cpt);
        int n = Math.min(before.messages().size(), now.messages().size());
        for (int i = 0; i < n; i++) {
            Message a = before.messages().get(i);
            Message b = now.messages().get(i);
            if (a.role() != b.role() || !a.content().equals(b.content()) || !a.toolCalls().equals(b.toolCalls())
                    || !Objects.equals(a.toolCallId(), b.toolCallId())) {
                break;
            }
            cached += TokenEstimator.estimate(b, cpt);
        }
        return cached;
    }

    public static ModelResponse reply(String content) {
        return new ModelResponse("scripted", "scripted", content, "", List.of(), FinishReason.STOP,
                new Usage(0, TokenEstimator.estimate(content), 0, 0), 1, 0);
    }

    public static ModelResponse toolCalls(ToolCall... calls) {
        return new ModelResponse("scripted", "scripted", "", "", List.of(calls), FinishReason.TOOL_CALLS,
                new Usage(0, 20 * calls.length, 0, 0), 1, 0);
    }

    @Override
    public String provider() {
        return "scripted";
    }

    @Override
    public String model() {
        return "scripted";
    }

    @Override
    public int contextWindow() {
        return contextWindow;
    }
}
