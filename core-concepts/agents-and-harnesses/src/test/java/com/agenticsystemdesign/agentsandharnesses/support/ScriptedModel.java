package com.agenticsystemdesign.agentsandharnesses.support;

import com.agenticsystemdesign.agentsandharnesses.contracts.ChatMessage;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelAdapter;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelCallException;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelReply;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolCall;
import com.agenticsystemdesign.agentsandharnesses.contracts.Usage;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import tools.jackson.databind.json.JsonMapper;

/**
 * The model the core tests talk to: a per-test script of turns, so a test can walk the lesson step by step and
 * throw in the faults a real model or provider produces. Every run walks its own copy of the script, so parallel
 * runs (admission, the suite) each see turn 1 first.
 *
 * <pre>{@code
 * model.use(ScriptedModel.script()
 *         .calls(call("read_file", "{\"path\":\"src/shop/Checkout.java\"}"),
 *                call("search_code", "{\"query\":\"SAVE10\"}"))     // two reads in one turn
 *         .garbled("edit_file")                                    // malformed arguments
 *         .fails(ModelCallException.Kind.SERVER_ERROR)             // this turn's call throws once
 *         .slowUntilCancelled()                                    // blocks until the activity is cancelled
 *         .call("read_file", "{\"path\":\"src/shop/Basket.java\"}").takes(Duration.ofMillis(1500))
 *         .finishes("Discount applied as an amount, not a rate"));
 * model.useForSubagents(ScriptedModel.script().says("Checkout calls DiscountPolicy.apply twice"));
 * model.failAfter(3, ModelCallException.Kind.OVERLOADED);          // every call after the 3rd throws
 * }</pre>
 *
 * Tool call ids are deterministic ({@code call_<turn>_<index>}). A script that runs out throws, so a test that
 * takes one turn more than it planned fails loudly.
 */
public class ScriptedModel implements ModelAdapter {

    private static final JsonMapper JSON = JsonMapper.shared();

    /** One scripted turn. */
    sealed interface Step permits Reply, Fail, Slow, Delayed { }

    record Reply(String text, List<ToolCall> calls) implements Step { }

    record Fail(ModelCallException.Kind kind) implements Step { }

    record Slow() implements Step { }

    record Delayed(Step step, long millis) implements Step { }

    /** A tool call without an id: the model assigns {@code call_<turn>_<index>} when it is replayed. */
    public static ToolCall call(String tool, String argumentsJson) {
        return new ToolCall(null, tool, argumentsJson);
    }

    public static Script script() {
        return new Script();
    }

    /** An ordered list of turns. Immutable once handed to {@link #use}. */
    public static final class Script {

        private final List<Step> steps = new ArrayList<>();

        /** A turn of tool calls (several in one turn: the harness may run read-only ones in parallel). */
        public Script calls(ToolCall... calls) {
            steps.add(new Reply("", List.of(calls)));
            return this;
        }

        /** A turn of one tool call. */
        public Script call(String tool, String argumentsJson) {
            return calls(ScriptedModel.call(tool, argumentsJson));
        }

        /** A turn of text only, no tool calls. */
        public Script says(String text) {
            steps.add(new Reply(text, List.of()));
            return this;
        }

        /** A turn of text and tool calls together. */
        public Script saysAndCalls(String text, ToolCall... calls) {
            steps.add(new Reply(text, List.of(calls)));
            return this;
        }

        /** A turn that calls {@code finish_task} with this summary. */
        public Script finishes(String summary) {
            return call("finish_task", JSON.writeValueAsString(Map.of("summary", summary)));
        }

        /** A turn that calls {@code tool} with arguments that aren't valid JSON. */
        public Script garbled(String tool) {
            return call(tool, "{\"path\": \"src/shop/Checkout.java\", ");
        }

        /** A turn whose call throws, once (the next attempt gets the next turn). */
        public Script fails(ModelCallException.Kind kind) {
            steps.add(new Fail(kind));
            return this;
        }

        /** A turn whose call never returns: it blocks until its thread is interrupted (the run was cancelled). */
        public Script slowUntilCancelled() {
            steps.add(new Slow());
            return this;
        }

        /** The last turn takes this long (real time) before it answers, like a slow model; it stops if cancelled. */
        public Script takes(Duration duration) {
            steps.add(new Delayed(steps.removeLast(), duration.toMillis()));
            return this;
        }

        /** The same turn {@code times} times in a row (loops, repeats, the turn cap). */
        public Script repeat(int times, ToolCall call) {
            for (int i = 0; i < times; i++) {
                calls(call);
            }
            return this;
        }

        List<Step> steps() {
            return List.copyOf(steps);
        }
    }

    private volatile List<Step> mainSteps = List.of();
    private volatile List<Step> subagentSteps = List.of();
    private final Map<String, AtomicInteger> cursors = new ConcurrentHashMap<>();
    private final List<ModelRequest> requests = Collections.synchronizedList(new ArrayList<>());
    private final AtomicInteger calls = new AtomicInteger();
    private volatile int failAfter = -1;
    private volatile ModelCallException.Kind failAfterKind;

    /** The script every main run walks. Resets per-run positions. */
    public void use(Script script) {
        mainSteps = script.steps();
        cursors.clear();
    }

    /** The script every subagent walks. */
    public void useForSubagents(Script script) {
        subagentSteps = script.steps();
    }

    /** From call {@code calls + 1} on, every call throws {@code kind} (counted across runs). */
    public void failAfter(int calls, ModelCallException.Kind kind) {
        this.failAfterKind = kind;
        this.failAfter = calls;
    }

    /** Back to an empty script, no faults, no recorded requests. Called before every test. */
    public void reset() {
        mainSteps = List.of();
        subagentSteps = List.of();
        cursors.clear();
        requests.clear();
        calls.set(0);
        failAfter = -1;
        failAfterKind = null;
    }

    /** Every request received, in order: the tests check that each one resends the whole history. */
    public List<ModelRequest> requests() {
        synchronized (requests) {
            return List.copyOf(requests);
        }
    }

    public List<ModelRequest> requests(String runId) {
        return requests().stream().filter(r -> runId.equals(r.runId())).toList();
    }

    /** Calls received, faults included. */
    public int calls() {
        return calls.get();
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
        return 8192;
    }

    @Override
    public ModelReply complete(ModelRequest request) {
        requests.add(request);
        int call = calls.incrementAndGet();
        if (failAfter >= 0 && call > failAfter) {
            throw new ModelCallException(failAfterKind, "scripted: every call after " + failAfter + " fails");
        }
        List<Step> steps = request.subagent() ? subagentSteps : mainSteps;
        String lane = request.runId() + (request.subagent() ? "/subagent" : "");
        int turn = cursors.computeIfAbsent(lane, k -> new AtomicInteger()).getAndIncrement();
        if (turn >= steps.size()) {
            throw new IllegalStateException("scripted model: " + lane + " asked for turn " + (turn + 1)
                    + " but the script has " + steps.size());
        }
        return answer(turn + 1, steps.get(turn), request);
    }

    private static ModelReply answer(int turn, Step step, ModelRequest request) {
        return switch (step) {
            case Reply reply -> reply(turn, reply, request);
            case Fail fail -> throw new ModelCallException(fail.kind(), "scripted fault on turn " + turn);
            case Slow ignored -> blockUntilInterrupted(turn);
            case Delayed delayed -> {
                pause(turn, delayed.millis());
                yield answer(turn, delayed.step(), request);
            }
        };
    }

    private static void pause(int turn, long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ModelCallException(ModelCallException.Kind.SERVER_ERROR,
                    "scripted turn " + turn + " cancelled while it took its time", 0, e);
        }
    }

    private static ModelReply reply(int turn, Reply reply, ModelRequest request) {
        var calls = new ArrayList<ToolCall>();
        for (int i = 0; i < reply.calls().size(); i++) {
            ToolCall c = reply.calls().get(i);
            calls.add(new ToolCall("call_" + turn + "_" + (i + 1), c.name(), c.argumentsJson()));
        }
        int inputChars = request.messages().stream().mapToInt(m -> m.content().length()).sum();
        int outputChars = reply.text().length() + calls.stream().mapToInt(c -> c.argumentsJson().length()).sum();
        var usage = new Usage(inputChars / 4 + 1, outputChars / 4 + 1, 0, 0, 0, 1);
        return new ModelReply(reply.text(), calls, usage, calls.isEmpty() ? "end_turn" : "tool_use");
    }

    private static ModelReply blockUntilInterrupted(int turn) {
        try {
            while (true) {
                Thread.sleep(50);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ModelCallException(ModelCallException.Kind.SERVER_ERROR,
                    "scripted slow turn " + turn + " cancelled", 0, e);
        }
    }

    /** The text of every message in a request, for assertions. */
    public static List<String> contents(ModelRequest request) {
        return request.messages().stream().map(ChatMessage::content).toList();
    }
}
