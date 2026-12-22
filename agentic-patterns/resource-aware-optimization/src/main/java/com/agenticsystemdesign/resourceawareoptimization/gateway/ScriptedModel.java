package com.agenticsystemdesign.resourceawareoptimization.gateway;

import com.agenticsystemdesign.resourceawareoptimization.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.resourceawareoptimization.gateway.ModelResponse.Usage;
import java.util.List;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A model that answers from a script, so tests and CI never call a real one. A test queues replies, tool calls and
 * failures in the order it needs them; when the queue is empty, {@link #respondWith} answers. Every request is kept, so
 * a test can check exactly what was sent.
 */
public class ScriptedModel implements ModelAdapter {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Function<ModelRequest, ModelResponse> DEFAULT = request -> reply("(scripted reply)");

    private final Queue<Function<ModelRequest, ModelResponse>> script = new ConcurrentLinkedQueue<>();
    private final List<ModelRequest> received = new CopyOnWriteArrayList<>();
    private volatile Function<ModelRequest, ModelResponse> fallback = DEFAULT;

    public ScriptedModel enqueueReply(String content) {
        return enqueue(request -> reply(content));
    }

    /** @param argumentsJson the arguments as the model wrote them; they may be broken on purpose */
    public ScriptedModel enqueueToolCall(String name, String argumentsJson) {
        return enqueue(request -> toolCall(name, argumentsJson));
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
        int input = TokenEstimator.estimate(request);
        Usage usage = new Usage(input, r.usage().outputTokens(), Math.min(r.usage().cachedInputTokens(), input),
                r.usage().reasoningTokens());
        return new ModelResponse(r.model(), r.content(), r.reasoning(), r.toolCalls(), r.finishReason(), usage, 0,
                r.modelMs(), 0);
    }

    public static ModelResponse reply(String content) {
        return response(content, List.of(), FinishReason.STOP, TokenEstimator.estimate(content));
    }

    public static ModelResponse toolCall(String name, String argumentsJson) {
        ToolCall call = new ToolCall("call_" + UUID.randomUUID().toString().substring(0, 8), name,
                parse(argumentsJson), argumentsJson);
        return response("", List.of(call), FinishReason.TOOL_CALLS, TokenEstimator.estimate(argumentsJson));
    }

    private static ModelResponse response(String content, List<ToolCall> calls, FinishReason finish, int outputTokens) {
        return new ModelResponse("scripted", content, "", calls, finish, new Usage(0, outputTokens, 0, 0), 0, -1, 0);
    }

    private static JsonNode parse(String argumentsJson) {
        try {
            JsonNode arguments = JSON.readTree(argumentsJson);
            return arguments.isObject() ? arguments : null;
        } catch (JacksonException e) {
            return null;
        }
    }

    @Override
    public String model() {
        return "scripted";
    }
}
