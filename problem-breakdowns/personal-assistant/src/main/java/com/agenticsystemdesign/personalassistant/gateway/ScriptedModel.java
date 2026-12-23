package com.agenticsystemdesign.personalassistant.gateway;

import com.agenticsystemdesign.personalassistant.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.personalassistant.gateway.ModelResponse.Timings;
import com.agenticsystemdesign.personalassistant.gateway.ModelResponse.Usage;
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
 * memory, answer-check) has its own queue, so a test scripts only the calls its lesson step is about. A step may be tied to the
 * context it answers ({@link #when}): it is used only by a call whose messages contain that text, so two tasks of one
 * user running side by side (dinner and flights) each get their own steps. An empty queue falls back to that purpose's
 * default (router: NEW; memory: nothing to remember; answer-check: no; agent: a short reply). Every request is kept, so a test can check
 * exactly what was sent. Reply text is streamed word by word, like a real provider.
 */
public class ScriptedModel implements ModelAdapter {

    public static final String AGENT = "agent";
    public static final String ROUTER = "router";
    public static final String MEMORY = "memory";
    /** The router's yes/no: does this message answer the question the assistant just asked? */
    public static final String ANSWER_CHECK = "answer-check";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private record Step(String contextContains, Function<ModelRequest, ModelResponse> answer) {

        boolean matches(ModelRequest request) {
            return contextContains == null
                    || request.messages().stream().anyMatch(m -> m.content().contains(contextContains));
        }
    }

    private final Map<String, Deque<Step>> scripts = new ConcurrentHashMap<>();
    private final List<ModelRequest> received = new CopyOnWriteArrayList<>();
    private final AtomicInteger callIds = new AtomicInteger();
    private final int contextWindow;

    public ScriptedModel(int contextWindow) {
        this.contextWindow = contextWindow;
    }

    // ── Scripting ────────────────────────────────────────────────────────────

    public ScriptedModel enqueue(String purpose, Function<ModelRequest, ModelResponse> step) {
        scripts.computeIfAbsent(purpose, p -> new ConcurrentLinkedDeque<>()).add(new Step(null, step));
        return this;
    }

    /** A step used only by a call whose context contains {@code text} (e.g. the task's first message). */
    public ScriptedModel when(String text, String purpose, Function<ModelRequest, ModelResponse> step) {
        scripts.computeIfAbsent(purpose, p -> new ConcurrentLinkedDeque<>()).add(new Step(text, step));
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

    /** In the task whose context contains {@code text}: the agent asks for one tool. */
    public ScriptedModel toolCallWhen(String text, String name, String argumentsJson) {
        return when(text, AGENT, request -> toolCalls(call(name, argumentsJson)));
    }

    /** In the task whose context contains {@code text}: the agent replies and ends its turn. */
    public ScriptedModel replyWhen(String text, String content) {
        return when(text, AGENT, request -> text(content));
    }

    /** The agent's provider fails the call (e.g. {@link ModelException#malformedToolCall}). */
    public ScriptedModel failure(ModelException failure) {
        return enqueue(AGENT, request -> {
            throw failure;
        });
    }

    /** A structured reply (router choice, memory update) for one call of {@code purpose}. */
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
        Function<ModelRequest, ModelResponse> step = next(request);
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

    /** The first queued step of this purpose that matches the call's context, taken off the queue. */
    private Function<ModelRequest, ModelResponse> next(ModelRequest request) {
        Deque<Step> queue = scripts.get(request.purpose());
        if (queue == null) {
            return null;
        }
        synchronized (queue) {
            for (var it = queue.iterator(); it.hasNext(); ) {
                Step step = it.next();
                if (step.matches(request)) {
                    it.remove();
                    return step.answer();
                }
            }
        }
        return null;
    }

    private static Function<ModelRequest, ModelResponse> fallback(String purpose) {
        return switch (purpose) {
            case ROUTER -> request -> text("{\"choice\":\"NEW\"}");
            case MEMORY -> request -> text("{\"profile_updates\":[],\"notes\":[]}");
            case ANSWER_CHECK -> request -> text("{\"answers\":false}");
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
