package com.agenticsystemdesign.evals.gateway;

import com.agenticsystemdesign.evals.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.evals.gateway.ModelResponse.Timings;
import com.agenticsystemdesign.evals.gateway.ModelResponse.Usage;
import com.agenticsystemdesign.evals.tokens.TokenEstimator;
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
 */
public class ScriptedModel implements ModelAdapter {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final Deque<Function<ModelRequest, ModelResponse>> script = new ConcurrentLinkedDeque<>();
    private final List<ModelRequest> received = new CopyOnWriteArrayList<>();
    private final AtomicInteger callIds = new AtomicInteger();
    private volatile Function<ModelRequest, ModelResponse> fallback = request -> reply("(scripted reply)");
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

    private ModelResponse answer(ModelRequest request, Function<ModelRequest, ModelResponse> step) {
        received.add(request);
        ModelResponse response = (step != null ? step : fallback).apply(request);
        int input = TokenEstimator.estimate(request.messages()) + TokenEstimator.estimateTools(request.tools(),
                TokenEstimator.DEFAULT_CHARS_PER_TOKEN);
        return new ModelResponse(response.provider(), response.model(), response.content(), response.reasoning(),
                response.toolCalls(), response.finishReason(),
                new Usage(input, response.usage().outputTokens(), 0, 0, response.usage().reasoningTokens()),
                response.timings(), 0, response.replay());
    }

    public static ModelResponse reply(String content) {
        return new ModelResponse("scripted", "scripted", content, "", List.of(), FinishReason.STOP,
                new Usage(0, TokenEstimator.estimate(content), 0, 0, 0), new Timings(-1, -1, -1, 1), 0);
    }

    public static ModelResponse toolCalls(ToolCall... calls) {
        return new ModelResponse("scripted", "scripted", "", "", List.of(calls), FinishReason.TOOL_CALLS,
                new Usage(0, 20 * calls.length, 0, 0, 0), new Timings(-1, -1, -1, 1), 0);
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
