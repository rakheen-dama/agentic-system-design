package com.agenticsystemdesign.llmfundamentals.gateway;

import com.agenticsystemdesign.llmfundamentals.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelResponse.Timings;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelResponse.Usage;
import com.agenticsystemdesign.llmfundamentals.tokens.TokenEstimator;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

/**
 * A model that answers from a script: the smoke tests (and CI) never call a real model. A test queues the
 * replies or failures it needs, in order; when the queue is empty, the fallback responder answers.
 * Every request is kept, so a test can check what was sent (or that nothing was).
 */
public class ScriptedModel implements ModelAdapter {

    private final Deque<Function<ModelRequest, ModelResponse>> script = new ConcurrentLinkedDeque<>();
    private final List<ModelRequest> received = new CopyOnWriteArrayList<>();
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

    public ScriptedModel enqueueFailure(ModelException failure) {
        script.add(request -> {
            throw failure;
        });
        return this;
    }

    /** Answers every request without a queued reply, e.g. by looking at what was asked. */
    public ScriptedModel respondWith(Function<ModelRequest, ModelResponse> responder) {
        this.fallback = responder;
        return this;
    }

    public List<ModelRequest> received() {
        return List.copyOf(received);
    }

    public void reset() {
        script.clear();
        received.clear();
        fallback = request -> reply("(scripted reply)");
    }

    @Override
    public ModelResponse complete(ModelRequest request, StreamListener listener) {
        received.add(request);
        Function<ModelRequest, ModelResponse> step = script.poll();
        ModelResponse response = (step != null ? step : fallback).apply(request);
        // Recount input from what was actually sent, so budgets and window checks see real sizes.
        ModelResponse sized = new ModelResponse(response.provider(), response.model(), response.content(),
                response.reasoning(), response.finishReason(),
                new Usage(TokenEstimator.estimate(request.messages()), response.usage().outputTokens(),
                        response.usage().cachedInputTokens(), response.usage().cacheWriteTokens(),
                        response.usage().reasoningTokens()),
                response.timings(), response.logprobs(), 0);
        if (!sized.reasoning().isEmpty()) {
            listener.onDelta(DeltaKind.REASONING, sized.reasoning());
        }
        if (!sized.content().isEmpty()) {
            listener.onDelta(DeltaKind.CONTENT, sized.content());
        }
        return sized;
    }

    @Override
    public int countTokens(String text) {
        return TokenEstimator.estimate(text);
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

    /** A plain answer. */
    public static ModelResponse reply(String content) {
        return response(content, "", FinishReason.STOP);
    }

    /** An answer that came after some reasoning. */
    public static ModelResponse reply(String content, String reasoning) {
        return response(content, reasoning, FinishReason.STOP);
    }

    /** The length limit ran out while the model was still reasoning: no answer at all. */
    public static ModelResponse reasoningTruncated(String reasoning) {
        return response("", reasoning, FinishReason.REASONING_TRUNCATED);
    }

    private static ModelResponse response(String content, String reasoning, FinishReason finish) {
        int reasoningTokens = TokenEstimator.estimate(reasoning);
        int out = TokenEstimator.estimate(content) + reasoningTokens;
        return new ModelResponse("scripted", "scripted", content, reasoning, finish,
                new Usage(0, out, 0, 0, reasoningTokens), new Timings(0, 0, 0, 0, 0, 0), List.of(), 0);
    }
}
