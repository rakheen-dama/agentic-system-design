package com.agenticsystemdesign.contextengineering.agent;

import com.agenticsystemdesign.contextengineering.gateway.Message;
import com.agenticsystemdesign.contextengineering.gateway.ModelGateway;
import com.agenticsystemdesign.contextengineering.gateway.ModelRequest;
import com.agenticsystemdesign.contextengineering.gateway.ModelResponse;
import com.agenticsystemdesign.contextengineering.gateway.ToolCall;
import com.agenticsystemdesign.contextengineering.tools.Tool;
import com.agenticsystemdesign.contextengineering.tools.Tool.ToolException;
import com.agenticsystemdesign.contextengineering.tools.ToolContext;
import com.agenticsystemdesign.contextengineering.tools.ToolSchemaValidator;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * The tool round trip from the lesson, in a loop. Each model turn ends when the model hands control back: with
 * a reply (done) or with tool requests. For each request our code validates the arguments, runs the tool if it is
 * in the toolset, and appends the result; then the whole context goes back for the next turn.
 *
 * <p>That is the price of lazy context: every tool use costs a decode, a round trip and another full prefill.
 * The trace keeps each turn's model time apart from its tool time, so the demo can show where a request's time
 * went.
 *
 * <p>What a small model gets wrong, and what this does about it:
 * <ul>
 *   <li>a tool that isn't in the toolset: refused, never run, and the model is told;</li>
 *   <li>arguments that don't parse or don't match the schema: the errors go back to the model, which can fix
 *       them; after {@code repairLimit} failures in a row the loop stops and hands over to a person;</li>
 *   <li>never finishing: {@code maxTurns} here, and the run's step cap in the gateway.</li>
 * </ul>
 * The agents-and-harnesses module builds the loop in depth (approvals, sandboxing, durable state).
 */
public class ToolLoop {

    public static final String HANDOVER = "I'm passing this to a colleague who can look into it properly. "
            + "They'll pick it up from here.";

    /** One model turn: what it asked for, and where the time went. */
    public record Turn(int n, String purpose, List<String> toolCalls, int inputTokens, int cachedInputTokens,
                       int outputTokens, long modelMs, long toolMs, double costUsd) { }

    /**
     * @param reply      the text for the customer
     * @param added      every message this loop appended to the context, in order
     * @param handedOver true when a limit stopped the loop instead of the model finishing
     */
    public record Result(String reply, List<Message> added, List<Turn> turns, boolean handedOver, String stopReason,
                         int failedCalls) { }

    /** Turns a tool result into what enters the conversation (the ResultLimiter, or nothing). */
    @FunctionalInterface
    public interface ResultFilter {

        ResultFilter NONE = (tool, text) -> text;

        String apply(String toolName, String text);
    }

    private final ModelGateway gateway;
    private final int repairLimit;

    public ToolLoop(ModelGateway gateway, int repairLimit) {
        this.gateway = gateway;
        this.repairLimit = repairLimit;
    }

    /**
     * @param base     the request to start from: run, purpose, context, output limit
     * @param toolset  read before every turn, so a tool loaded by find_tools is offered on the next turn
     * @param onAppend called with each message as it is added (the session persists them)
     */
    public Result run(ModelRequest base, Supplier<List<Tool>> toolset, ToolContext ctx, int maxTurns,
                      ResultFilter filter, Consumer<Message> onAppend) {
        List<Message> context = new ArrayList<>(base.messages());
        List<Message> added = new ArrayList<>();
        List<Turn> turns = new ArrayList<>();
        int failedInARow = 0;
        int failed = 0;
        for (int n = 1; n <= maxTurns; n++) {
            List<Tool> tools = toolset.get();
            ModelResponse response = gateway.complete(base.withMessages(context)
                    .withTools(tools.stream().map(Tool::definition).toList()));
            Message assistant = response.toMessage();
            append(assistant, context, added, onAppend);
            long toolNanos = 0;
            List<ToolCall> calls = response.toolCalls();
            for (int i = 0; i < calls.size(); i++) {
                ToolCall call = calls.get(i);
                long start = System.nanoTime();
                Outcome outcome;
                try {
                    outcome = execute(call, tools, ctx);
                } catch (RuntimeException e) {
                    // A limit hit inside a tool (a subagent's budget, step cap or window): every call the model made
                    // still gets a result, so the stored conversation stays valid (a tool call with no result is
                    // a request providers reject), then the limit goes up to the caller.
                    for (ToolCall unanswered : calls.subList(i, calls.size())) {
                        append(Message.toolResult(unanswered, "ERROR: not completed: " + e.getMessage()), context,
                                added, onAppend);
                    }
                    throw e;
                }
                toolNanos += System.nanoTime() - start;
                failedInARow = outcome.ok() ? 0 : failedInARow + 1;
                failed += outcome.ok() ? 0 : 1;
                String text = outcome.ok() ? filter.apply(call.name(), outcome.text()) : outcome.text();
                append(Message.toolResult(call, text), context, added, onAppend);
            }
            var u = response.usage();
            turns.add(new Turn(n, base.purpose(), response.toolCalls().stream().map(ToolCall::name).toList(),
                    u.inputTokens(), u.cachedInputTokens(), u.outputTokens(), response.timings().totalMs(),
                    TimeUnit.NANOSECONDS.toMillis(toolNanos), response.costUsd()));
            if (!assistant.hasToolCalls()) {
                return new Result(response.content(), added, turns, false, "model finished", failed);
            }
            if (failedInARow > repairLimit) {
                return handOver(added, turns, context, onAppend, failed,
                        "%d failed tool calls in a row (repair limit %d)".formatted(failedInARow, repairLimit));
            }
        }
        return handOver(added, turns, context, onAppend, failed, "reached %d model turns".formatted(maxTurns));
    }

    private Result handOver(List<Message> added, List<Turn> turns, List<Message> context, Consumer<Message> onAppend,
                            int failed, String why) {
        append(Message.assistant(HANDOVER).withSection("handover"), context, added, onAppend);
        return new Result(HANDOVER, added, turns, true, why, failed);
    }

    private record Outcome(boolean ok, String text) { }

    /** Deny by default, then validate, then run. Every refusal is a tool result the model can read. */
    private Outcome execute(ToolCall call, List<Tool> tools, ToolContext ctx) {
        Tool tool = tools.stream().filter(t -> t.name().equals(call.name())).findFirst().orElse(null);
        if (tool == null) {
            return new Outcome(false, "ERROR: there is no tool called '%s' here. Available: %s.".formatted(
                    call.name(), String.join(", ", tools.stream().map(Tool::name).toList())));
        }
        if (call.arguments() == null) {
            return new Outcome(false, "ERROR: the arguments for %s are not valid JSON: %s. Send a JSON object."
                    .formatted(call.name(), call.rawArguments()));
        }
        List<String> errors = ToolSchemaValidator.validate(tool.definition().parameters(), call.arguments());
        if (!errors.isEmpty()) {
            return new Outcome(false, "ERROR: %s was not run: %s. Fix the arguments and call it again."
                    .formatted(call.name(), String.join("; ", errors)));
        }
        try {
            return new Outcome(true, tool.handler().run(call.arguments(), ctx));
        } catch (ToolException | NoSuchElementException e) {
            return new Outcome(false, "ERROR: " + e.getMessage());
        }
    }

    private static void append(Message m, List<Message> context, List<Message> added, Consumer<Message> onAppend) {
        context.add(m);
        added.add(m);
        onAppend.accept(m);
    }
}
