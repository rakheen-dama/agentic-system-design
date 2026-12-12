package com.agenticsystemdesign.contextengineering.gateway;

import com.agenticsystemdesign.contextengineering.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.contextengineering.gateway.ModelResponse.Timings;
import com.agenticsystemdesign.contextengineering.gateway.ModelResponse.Usage;
import com.agenticsystemdesign.contextengineering.tokens.TokenEstimator;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A model that answers from a script: the smoke tests (and CI) never call a real model. A test queues the
 * replies, tool calls or failures it needs, in order; when the queue is empty, the fallback responder answers.
 * Every request is kept, so a test can check exactly what was sent.
 *
 * <p>It also imitates a provider's prefix cache, so the cache lessons can be smoke-tested: the cached part of a
 * request is the run of leading messages (and the tool list) identical to the previous request's.
 */
public class ScriptedModel implements ModelAdapter {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final Deque<Function<ModelRequest, ModelResponse>> script = new ConcurrentLinkedDeque<>();
    private final List<ModelRequest> received = new CopyOnWriteArrayList<>();
    private final AtomicInteger callIds = new AtomicInteger();
    private volatile Function<ModelRequest, ModelResponse> fallback = request -> reply("(scripted reply)");
    private volatile ModelRequest previous;
    private final int contextWindow;

    public ScriptedModel(int contextWindow) {
        this.contextWindow = contextWindow;
    }

    public ScriptedModel enqueue(ModelResponse response) {
        script.add(request -> response);
        return this;
    }

    public ScriptedModel enqueueReply(String content) {
        return enqueue(reply(content));
    }

    /** One assistant turn that asks for a tool, with arguments written as JSON (or as broken JSON, on purpose). */
    public ScriptedModel enqueueToolCall(String name, String argumentsJson) {
        script.add(request -> toolCalls(call(name, argumentsJson)));
        return this;
    }

    public ScriptedModel enqueue(Function<ModelRequest, ModelResponse> step) {
        script.add(step);
        return this;
    }

    public ScriptedModel enqueueFailure(ModelException failure) {
        script.add(request -> {
            throw failure;
        });
        return this;
    }

    public ScriptedModel respondWith(Function<ModelRequest, ModelResponse> responder) {
        this.fallback = responder;
        return this;
    }

    public List<ModelRequest> received() {
        return List.copyOf(received);
    }

    public ModelRequest lastRequest() {
        return received.getLast();
    }

    public void reset() {
        script.clear();
        received.clear();
        previous = null;
        fallback = request -> reply("(scripted reply)");
    }

    public ToolCall call(String name, String argumentsJson) {
        JsonNode args;
        try {
            args = JSON.readTree(argumentsJson);
        } catch (RuntimeException e) {
            args = null;
        }
        return new ToolCall("call_" + callIds.incrementAndGet(), name, args, argumentsJson);
    }

    @Override
    public ModelResponse complete(ModelRequest request) {
        return answer(request, script.poll());
    }

    @Override
    public ModelResponse compact(ModelRequest request, String instructions) {
        return answer(request, script.poll());
    }

    private ModelResponse answer(ModelRequest request, Function<ModelRequest, ModelResponse> step) {
        received.add(request);
        ModelResponse response = (step != null ? step : fallback).apply(request);
        int input = TokenEstimator.estimate(request.messages()) + TokenEstimator.estimateTools(request.tools(),
                DEFAULT_CHARS);
        int cached = cachedPrefix(previous, request);
        previous = request;
        return new ModelResponse(response.provider(), response.model(), response.content(), response.reasoning(),
                response.toolCalls(), response.finishReason(),
                new Usage(input, response.usage().outputTokens(), cached, 0, response.usage().reasoningTokens()),
                response.timings(), response.compaction(), 0);
    }

    private static final double DEFAULT_CHARS = TokenEstimator.DEFAULT_CHARS_PER_TOKEN;

    /** Tokens of the leading messages this request shares with the last one; none if the tool list changed. */
    static int cachedPrefix(ModelRequest before, ModelRequest now) {
        if (before == null || !before.tools().equals(now.tools())) {
            return 0;
        }
        int cached = TokenEstimator.estimateTools(now.tools(), DEFAULT_CHARS);
        int n = Math.min(before.messages().size(), now.messages().size());
        for (int i = 0; i < n; i++) {
            Message a = before.messages().get(i);
            Message b = now.messages().get(i);
            if (!sameRendered(a, b)) {
                break;
            }
            cached += TokenEstimator.estimate(b, DEFAULT_CHARS);
        }
        return cached;
    }

    /** What the model sees: the section tag is ours, not the model's, so it doesn't count. */
    private static boolean sameRendered(Message a, Message b) {
        return a.role() == b.role() && a.content().equals(b.content()) && a.toolCalls().equals(b.toolCalls())
                && java.util.Objects.equals(a.toolCallId(), b.toolCallId());
    }

    public static ModelResponse reply(String content) {
        return new ModelResponse("scripted", "scripted", content, "", List.of(), FinishReason.STOP,
                new Usage(0, TokenEstimator.estimate(content), 0, 0, 0), new Timings(-1, -1, -1, 1), null, 0);
    }

    public static ModelResponse toolCalls(ToolCall... calls) {
        return new ModelResponse("scripted", "scripted", "", "", List.of(calls), FinishReason.TOOL_CALLS,
                new Usage(0, 20 * calls.length, 0, 0, 0), new Timings(-1, -1, -1, 1), null, 0);
    }

    public static ModelResponse compaction(String summary) {
        return new ModelResponse("scripted", "scripted", "", "", List.of(), FinishReason.COMPACTION,
                new Usage(0, TokenEstimator.estimate(summary), 0, 0, 0), new Timings(-1, -1, -1, 1),
                new CompactionBlock(summary, "scripted-signature"), 0);
    }

    @Override
    public boolean supportsCompaction() {
        return true;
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
