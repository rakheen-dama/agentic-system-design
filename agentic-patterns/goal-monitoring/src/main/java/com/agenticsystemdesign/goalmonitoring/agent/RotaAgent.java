package com.agenticsystemdesign.goalmonitoring.agent;

import com.agenticsystemdesign.goalmonitoring.gateway.Message;
import com.agenticsystemdesign.goalmonitoring.gateway.ModelException;
import com.agenticsystemdesign.goalmonitoring.gateway.ModelGateway;
import com.agenticsystemdesign.goalmonitoring.gateway.ModelRequest;
import com.agenticsystemdesign.goalmonitoring.gateway.ModelResponse;
import com.agenticsystemdesign.goalmonitoring.gateway.ToolCall;
import com.agenticsystemdesign.goalmonitoring.run.Run;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * An ordinary tool-calling agent, one turn at a time: one model call, then the tools it asked for. It can change the
 * draft and it can say that it is done. Whether that is true, and whether there is another turn, isn't decided here.
 */
@Component
public class RotaAgent {

    private static final int MAX_OUTPUT_TOKENS = 600;

    private final ModelGateway gateway;

    public RotaAgent(ModelGateway gateway) {
        this.gateway = gateway;
    }

    /**
     * Takes one turn and adds it to the conversation. A turn that calls nothing readable is a turn all the same.
     *
     * @throws com.agenticsystemdesign.goalmonitoring.run.LimitException when the run can't pay for another call
     * @throws ModelException when the model is out of reach
     */
    public AgentTurn take(Run run, List<Message> conversation, RotaTools tools) {
        ModelResponse reply;
        try {
            reply = gateway.complete(run, new ModelRequest("agent", conversation, tools.definitions(),
                    MAX_OUTPUT_TOKENS, false, null, null));
        } catch (ModelException e) {
            if (e.kind() != ModelException.Kind.MALFORMED_TOOL_CALL) {
                throw e;
            }
            conversation.add(Message.user(Prompts.UNREADABLE_CALL));
            return AgentTurn.without("wrote a tool call that could not be read");
        }
        if (reply.toolCalls().isEmpty()) {
            // Not a claim, even if it says "done": a small model thinks aloud this way.
            conversation.add(reply.toMessage());
            conversation.add(Message.user(Prompts.NO_TOOL));
            return AgentTurn.without("wrote text and called no tool");
        }
        return act(reply.toMessage(), conversation, tools);
    }

    /** Plays a turn the harness made up, as if the model had asked for it. */
    public AgentTurn play(InjectedTurn injected, List<Message> conversation, RotaTools tools) {
        return act(Message.assistant("", injected.calls()), conversation, tools);
    }

    /** Runs every call, in order. {@code finish} gets its answer later, when the rota has been measured. */
    private static AgentTurn act(Message reply, List<Message> conversation, RotaTools tools) {
        conversation.add(reply);
        String claim = null;
        List<String> changes = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        List<ToolCall> finishCalls = new ArrayList<>();
        for (ToolCall call : reply.toolCalls()) {
            if (call.name().equals(RotaTools.FINISH)) {
                claim = RotaTools.argument(call, "summary");
                finishCalls.add(call);
                continue;
            }
            RotaTools.Used used = tools.use(call);
            conversation.add(Message.toolResult(call, used.result()));
            if (used.change() != null) {
                changes.add(used.change());
            } else {
                notes.add("refused " + used.refused());
            }
        }
        return new AgentTurn(claim, changes, notes, finishCalls);
    }
}
