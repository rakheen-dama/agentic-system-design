package com.agenticsystemdesign.incidentinvestigationagent.gateway;

import com.agenticsystemdesign.incidentinvestigationagent.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ModelResponse.Usage;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/**
 * A model that answers from a script: the smoke tests and CI never call a real model. Each role has its own queue of
 * replies, and a queue can be narrowed to one author (a subagent {@code inv-1-r1-l2}), so parallel leads each get
 * their own steps. A call takes the first reply queued for its role and author, else for its role; an empty queue
 * answers {@link #DONE}. Every request is kept, so a test can check exactly what each role was sent.
 *
 * <pre>{@code
 * model.on(Role.LEAD)
 *      .calls("query_metrics", "{\"service\":\"checkout-api\",\"metric\":\"http_error_ratio\"}")
 *      .calls(model.call("get_errors", "{\"service\":\"checkout-api\"}"),      // two calls in one turn
 *             model.call("get_recent_changes", "{\"service\":\"checkout-api\"}"))
 *      .malformed()                                                           // a garbled tool call
 *      .says("Checkout fails on payments timeouts.");
 * model.on(Role.SUBAGENT, "inv-1-r1-l1").calls("report_lead", "{...}");
 * model.on(Role.LEAD).hangs();                                                // blocks until interrupted
 * }</pre>
 */
public class ScriptedModel implements ModelAdapter {

    /** What an empty queue answers. */
    public static final String DONE = "(scripted: nothing more to do)";

    /** One call the model received, with who made it. */
    public record Received(Role role, String author, ModelRequest request) {

        /** Everything the call's context says, joined. */
        public String text() {
            return String.join("\n", request.messages().stream().map(Message::content).toList());
        }
    }

    private record Key(Role role, String author) { }

    private final Map<Key, Deque<Function<ModelRequest, ModelResponse>>> queues = new ConcurrentHashMap<>();
    private final List<Received> received = new CopyOnWriteArrayList<>();
    private final AtomicInteger callIds = new AtomicInteger();
    private final AtomicInteger hanging = new AtomicInteger();

    // ── Scripting ────────────────────────────────────────────────────────────

    /** The replies for every author of {@code role}. */
    public Script on(Role role) {
        return new Script(new Key(role, null));
    }

    /** The replies for one author of {@code role} (they come before the role's general ones). */
    public Script on(Role role, String author) {
        return new Script(new Key(role, author));
    }

    /** A tool call with arguments written as JSON (or as broken JSON, on purpose). */
    public ToolCall call(String name, String argumentsJson) {
        return new ToolCall("call_" + callIds.incrementAndGet(), name, argumentsJson);
    }

    /** Appends replies to one queue, in the order the calls will take them. */
    public final class Script {

        private final Key key;

        private Script(Key key) {
            this.key = key;
        }

        /** The model asks for one tool. */
        public Script calls(String name, String argumentsJson) {
            return answers(request -> toolCalls(call(name, argumentsJson)));
        }

        /** The model asks for several tools in one turn (they run in parallel). */
        public Script calls(ToolCall... calls) {
            return answers(request -> toolCalls(calls));
        }

        /** The model replies with text and asks for nothing. */
        public Script says(String text) {
            return answers(request -> text(text));
        }

        /** The model writes a tool call its provider can't parse (Ollama's XML error, seen live). */
        public Script malformed() {
            return fails(ModelException.malformedToolCall("XML syntax error on line 3: unexpected EOF (scripted)"));
        }

        /** The provider fails the call. */
        public Script fails(ModelException failure) {
            return answers(request -> {
                throw failure;
            });
        }

        /** The call never returns until its thread is interrupted (an activity cancelled at the hard limit). */
        public Script hangs() {
            return answers(request -> {
                hanging.incrementAndGet();
                try {
                    Thread.sleep(Long.MAX_VALUE);
                    throw new IllegalStateException("unreachable");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new CancellationException("scripted call interrupted");
                } finally {
                    hanging.decrementAndGet();
                }
            });
        }

        /** Any reply, built from the request (e.g. a summary that quotes an evidence id from the context). */
        public Script answers(Function<ModelRequest, ModelResponse> reply) {
            queues.computeIfAbsent(key, k -> new ConcurrentLinkedDeque<>()).add(reply);
            return this;
        }
    }

    public List<Received> received() {
        return List.copyOf(received);
    }

    public List<Received> received(Role role) {
        return received.stream().filter(r -> r.role() == role).toList();
    }

    /** Calls blocked in {@link Script#hangs()} right now. */
    public int hanging() {
        return hanging.get();
    }

    public void reset() {
        queues.clear();
        received.clear();
    }

    // ── The adapter ──────────────────────────────────────────────────────────

    @Override
    public ModelResponse complete(ModelRequest request, CallOptions options) {
        received.add(new Received(options.role(), options.author(), request));
        Function<ModelRequest, ModelResponse> reply = next(new Key(options.role(), options.author()));
        if (reply == null) {
            reply = next(new Key(options.role(), null));
        }
        ModelResponse response = (reply != null ? reply : (Function<ModelRequest, ModelResponse>) r -> text(DONE))
                .apply(request);
        int input = TokenEstimator.estimate(request.messages(), charsPerToken())
                + TokenEstimator.estimateTools(request.tools(), charsPerToken());
        return new ModelResponse(provider(), model(), response.content(), response.reasoning(),
                response.toolCalls(), response.finishReason(),
                new Usage(input, response.usage().outputTokens(), 0, 0, response.usage().reasoningTokens()), 1, 0);
    }

    private Function<ModelRequest, ModelResponse> next(Key key) {
        Deque<Function<ModelRequest, ModelResponse>> queue = queues.get(key);
        return queue == null ? null : queue.pollFirst();
    }

    public static ModelResponse text(String content) {
        return new ModelResponse("scripted", "scripted", content, "", List.of(), FinishReason.STOP,
                new Usage(0, TokenEstimator.estimate(content), 0, 0, 0), 1, 0);
    }

    public static ModelResponse toolCalls(ToolCall... calls) {
        return new ModelResponse("scripted", "scripted", "", "", List.of(calls), FinishReason.TOOL_CALLS,
                new Usage(0, 20 * calls.length, 0, 0, 0), 1, 0);
    }

    @Override
    public String provider() {
        return "scripted";
    }

    @Override
    public String model() {
        return "scripted";
    }
}
