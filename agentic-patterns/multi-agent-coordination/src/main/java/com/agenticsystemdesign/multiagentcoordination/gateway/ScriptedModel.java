package com.agenticsystemdesign.multiagentcoordination.gateway;

import com.agenticsystemdesign.multiagentcoordination.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.multiagentcoordination.gateway.ModelResponse.Usage;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

/**
 * A model that answers from a script, so tests and CI never call a real one. A test queues replies and
 * failures in the order it needs them; when the queue is empty, {@link #respondWith} answers. Every request is kept, so
 * a test can check exactly what was sent.
 */
public class ScriptedModel implements ModelAdapter {

    private static final Function<ModelRequest, ModelResponse> DEFAULT = request -> reply("(scripted reply)");

    private final Queue<Function<ModelRequest, ModelResponse>> script = new ConcurrentLinkedQueue<>();
    private final List<ModelRequest> received = new CopyOnWriteArrayList<>();
    private volatile Function<ModelRequest, ModelResponse> fallback = DEFAULT;

    public ScriptedModel enqueueReply(String content) {
        return enqueue(request -> reply(content));
    }

    public ScriptedModel enqueueFailure(ModelException failure) {
        return enqueue(request -> {
            throw failure;
        });
    }

    /** A step that looks at the request first, or waits: it runs on the caller's thread and holds no lock. */
    public ScriptedModel enqueue(Function<ModelRequest, ModelResponse> step) {
        script.add(step);
        return this;
    }

    /** Answers every request the queue has no step for. */
    public ScriptedModel respondWith(Function<ModelRequest, ModelResponse> responder) {
        fallback = responder;
        return this;
    }

    public List<ModelRequest> received() {
        return List.copyOf(received);
    }

    public void reset() {
        script.clear();
        received.clear();
        fallback = DEFAULT;
    }

    @Override
    public ModelResponse complete(ModelRequest request) {
        received.add(request);
        Function<ModelRequest, ModelResponse> step = script.poll();
        ModelResponse r = (step != null ? step : fallback).apply(request);
        return new ModelResponse(r.model(), r.content(), r.finishReason(), new Usage(TokenEstimator.estimate(request),
                r.usage().outputTokens(), r.usage().cachedInputTokens()), 0, r.modelMs(), 0);
    }

    public static ModelResponse reply(String content) {
        return new ModelResponse("scripted", content, FinishReason.STOP,
                new Usage(0, TokenEstimator.estimate(content), 0), 0, -1, 0);
    }

    @Override
    public String model() {
        return "scripted";
    }
}
