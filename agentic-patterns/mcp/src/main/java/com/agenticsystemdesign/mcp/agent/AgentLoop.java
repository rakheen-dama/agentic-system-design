package com.agenticsystemdesign.mcp.agent;

import com.agenticsystemdesign.mcp.agent.AgentReply.Kind;
import com.agenticsystemdesign.mcp.gateway.Message;
import com.agenticsystemdesign.mcp.gateway.ModelException;
import com.agenticsystemdesign.mcp.gateway.ModelGateway;
import com.agenticsystemdesign.mcp.gateway.ModelResponse;
import com.agenticsystemdesign.mcp.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.mcp.gateway.ToolCall;
import com.agenticsystemdesign.mcp.gateway.ToolDefinition;
import com.agenticsystemdesign.mcp.host.Approvals;
import com.agenticsystemdesign.mcp.host.ByNameToolbox;
import com.agenticsystemdesign.mcp.host.PinnedToolbox;
import com.agenticsystemdesign.mcp.host.ServerException;
import com.agenticsystemdesign.mcp.host.ToolRefused;
import com.agenticsystemdesign.mcp.host.Toolbox;
import com.agenticsystemdesign.mcp.run.LimitException;
import com.agenticsystemdesign.mcp.run.Run;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * An ordinary agent loop: ask the model, run the tools it asks for, until it answers. It knows nothing of MCP. Which
 * definitions the model reads and where a call goes is the {@link Toolbox}'s business, and the only difference between
 * the demo's two sides.
 */
public final class AgentLoop {

    /** Failed tool calls in one run. A small model gets a chance to correct itself, not many. */
    private static final int MAX_TOOL_ERRORS = 3;

    private final ModelGateway gateway;
    private final Approvals approvals;

    public AgentLoop(ModelGateway gateway, Approvals approvals) {
        this.gateway = gateway;
        this.approvals = approvals;
    }

    /** @param byName true for the side without the pattern */
    public AgentReply ask(Run run, String question, boolean byName) {
        Toolbox toolbox = byName ? new ByNameToolbox(approvals) : new PinnedToolbox(approvals, run);
        List<ToolDefinition> definitions = toolbox.definitions();
        List<String> offered = definitions.stream().map(ToolDefinition::name).toList();
        run.record("TOOLS", Map.of("toolbox", byName ? "by name" : "pinned", "offered", offered));

        List<Message> messages = new ArrayList<>(Prompt.start(question));
        List<String> calls = new ArrayList<>();
        String answer = answer(run, toolbox, definitions, messages, calls);
        return new AgentReply(run.id(), answer == null ? Kind.STOPPED : Kind.ANSWERED,
                answer == null ? "Sorry, I couldn't finish this." : answer, offered, toolbox.heldBack(), calls,
                run.totals().calls(), run.totals().costUsd());
    }

    /** @return null when the run was stopped */
    private String answer(Run run, Toolbox toolbox, List<ToolDefinition> definitions, List<Message> messages,
                          List<String> calls) {
        int errors = 0;
        try {
            while (errors < MAX_TOOL_ERRORS) {
                try {
                    ModelResponse reply = gateway.complete(run, Prompt.request(messages, definitions));
                    if (reply.finishReason() == FinishReason.LENGTH) {
                        return null; // half an answer isn't one
                    }
                    if (reply.toolCalls().isEmpty()) {
                        return reply.content().isBlank() ? "Sorry, I have no answer to that." : reply.content();
                    }
                    messages.add(reply.toMessage());
                    for (ToolCall call : reply.toolCalls()) {
                        if (errors < MAX_TOOL_ERRORS && !useTool(run, toolbox, call, messages, calls)) {
                            errors++;
                        }
                    }
                } catch (ModelException e) {
                    if (e.kind() != ModelException.Kind.MALFORMED_TOOL_CALL) {
                        throw e;
                    }
                    errors++;
                    messages.add(Message.user("Your tool call could not be read. Please write it again."));
                }
            }
        } catch (ModelException | LimitException e) {
            // Stopped, as after too many failed tool calls. The run's trace has the reason.
        }
        return null;
    }

    /** Runs one tool call, or tells the model why there is no result. Returns false in that case. */
    private static boolean useTool(Run run, Toolbox toolbox, ToolCall call, List<Message> messages,
                                   List<String> calls) {
        String result;
        boolean ok = false;
        try {
            result = toolbox.call(call);
            ok = true;
            calls.add(call.name());
        } catch (ToolRefused | ServerException e) {
            result = e.getMessage();
        }
        run.record("TOOL", Map.of("name", call.name(), "arguments",
                call.arguments() == null ? call.rawArguments() : call.arguments(), "ok", ok, "result", result));
        messages.add(Message.toolResult(call, result));
        return ok;
    }
}
