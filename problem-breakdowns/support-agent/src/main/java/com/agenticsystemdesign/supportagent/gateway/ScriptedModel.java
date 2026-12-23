package com.agenticsystemdesign.supportagent.gateway;

import com.agenticsystemdesign.supportagent.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.supportagent.gateway.ModelResponse.Timings;
import com.agenticsystemdesign.supportagent.gateway.ModelResponse.Usage;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A model that answers from a script: the smoke tests and CI never call a real model. Each purpose (agent, router,
 * judge, compaction) has its own queue, so a test scripts only the calls its lesson step is about; an empty queue
 * falls back to that purpose's default (router: STRONG; judge: UNDECIDED; compaction: an empty state record; agent:
 * a short reply). Every request is kept, so a test can check exactly what was sent. Reply text is streamed word by
 * word, like a real provider.
 */
public class ScriptedModel implements ModelAdapter {

    public static final String AGENT = "agent";
    public static final String ROUTER = "router";
    public static final String JUDGE = "judge";
    public static final String COMPACTION = "compaction";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final Map<String, Deque<Function<ModelRequest, ModelResponse>>> scripts = new ConcurrentHashMap<>();
    private final List<ModelRequest> received = new CopyOnWriteArrayList<>();
    private final AtomicInteger callIds = new AtomicInteger();
    private final int contextWindow;

    public ScriptedModel(int contextWindow) {
        this.contextWindow = contextWindow;
    }

    // ── Scripting ────────────────────────────────────────────────────────────

    public ScriptedModel enqueue(String purpose, Function<ModelRequest, ModelResponse> step) {
        scripts.computeIfAbsent(purpose, p -> new ConcurrentLinkedDeque<>()).add(step);
        return this;
    }

    /** The agent replies with text and ends its turn. */
    public ScriptedModel reply(String content) {
        return enqueue(AGENT, request -> text(content));
    }

    /** The agent asks for one tool, with arguments written as JSON (or as broken JSON, on purpose). */
    public ScriptedModel toolCall(String name, String argumentsJson) {
        return enqueue(AGENT, request -> toolCalls(call(name, argumentsJson)));
    }

    /** The agent's provider fails the call (e.g. {@link ModelException#malformedToolCall}). */
    public ScriptedModel failure(ModelException failure) {
        return enqueue(AGENT, request -> {
            throw failure;
        });
    }

    /** A structured reply (router decision, judge verdict, compaction record) for one call of {@code purpose}. */
    public ScriptedModel json(String purpose, String json) {
        return enqueue(purpose, request -> text(json));
    }

    public List<ModelRequest> received() {
        return List.copyOf(received);
    }

    public List<ModelRequest> received(String purpose) {
        return received.stream().filter(r -> purpose.equals(r.purpose())).toList();
    }

    public void reset() {
        scripts.clear();
        received.clear();
    }

    public ToolCall call(String name, String argumentsJson) {
        JsonNode args;
        try {
            args = JSON.readTree(argumentsJson);
            if (!args.isObject()) {
                args = null;
            }
        } catch (RuntimeException e) {
            args = null;
        }
        return new ToolCall("call_" + callIds.incrementAndGet(), name, args, argumentsJson);
    }

    // ── The adapter ──────────────────────────────────────────────────────────

    @Override
    public ModelResponse complete(ModelRequest request, DeltaSink sink) {
        received.add(request);
        Deque<Function<ModelRequest, ModelResponse>> queue = scripts.get(request.purpose());
        Function<ModelRequest, ModelResponse> step = queue == null ? null : queue.poll();
        ModelResponse response = (step != null ? step : fallback(request.purpose())).apply(request);
        long ttft = -1;
        if (!response.content().isEmpty() && request.responseSchema() == null) {
            ttft = 1;
            for (String word : response.content().split("(?<= )")) {
                sink.text(word);
            }
        }
        int input = TokenEstimator.estimate(request.messages(), charsPerToken())
                + TokenEstimator.estimateTools(request.tools(), charsPerToken());
        return new ModelResponse(provider(), model(), response.content(), response.reasoning(),
                response.toolCalls(), response.finishReason(),
                new Usage(input, response.usage().outputTokens(), 0, 0, response.usage().reasoningTokens()),
                new Timings(ttft, -1, -1, 1), 0, response.replay());
    }

    private static Function<ModelRequest, ModelResponse> fallback(String purpose) {
        return switch (purpose) {
            case ROUTER -> request -> text("{\"route\":\"STRONG\",\"reason\":\"scripted default\"}");
            case JUDGE -> request -> text("{\"verdict\":\"UNDECIDED\",\"cited_evidence\":[],"
                    + "\"reasoning\":\"scripted default\"}");
            case COMPACTION -> request -> text("{\"items_in_question\":[],\"customer_constraints\":[],"
                    + "\"verified_facts\":[],\"open_questions\":[]}");
            default -> request -> text("(scripted reply)");
        };
    }

    public static ModelResponse text(String content) {
        return new ModelResponse("scripted", "scripted", content, "", List.of(), FinishReason.STOP,
                new Usage(0, TokenEstimator.estimate(content), 0, 0, 0), Timings.NONE, 0);
    }

    public static ModelResponse toolCalls(ToolCall... calls) {
        return new ModelResponse("scripted", "scripted", "", "", List.of(calls), FinishReason.TOOL_CALLS,
                new Usage(0, 20 * calls.length, 0, 0, 0), Timings.NONE, 0);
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
