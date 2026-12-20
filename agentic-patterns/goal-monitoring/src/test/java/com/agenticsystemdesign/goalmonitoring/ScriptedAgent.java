package com.agenticsystemdesign.goalmonitoring;

import com.agenticsystemdesign.goalmonitoring.agent.InjectedTurn;
import com.agenticsystemdesign.goalmonitoring.agent.RotaAgent;
import com.agenticsystemdesign.goalmonitoring.festival.Rota;
import com.agenticsystemdesign.goalmonitoring.gateway.Message;
import com.agenticsystemdesign.goalmonitoring.gateway.ModelGateway;
import com.agenticsystemdesign.goalmonitoring.gateway.ModelResponse;
import com.agenticsystemdesign.goalmonitoring.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.goalmonitoring.gateway.ModelResponse.Usage;
import com.agenticsystemdesign.goalmonitoring.gateway.Price;
import com.agenticsystemdesign.goalmonitoring.gateway.Retry;
import com.agenticsystemdesign.goalmonitoring.gateway.ScriptedModel;
import com.agenticsystemdesign.goalmonitoring.gateway.ToolCall;
import com.agenticsystemdesign.goalmonitoring.goal.GoalContract;
import com.agenticsystemdesign.goalmonitoring.monitor.Oversight;
import com.agenticsystemdesign.goalmonitoring.run.Run;
import com.agenticsystemdesign.goalmonitoring.supervise.GoalReport;
import com.agenticsystemdesign.goalmonitoring.supervise.GoalSupervisor;
import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;

/** A supervised agent as plain objects, with a scripted model behind it. One string is one turn. */
public class ScriptedAgent {

    public final ScriptedModel model = new ScriptedModel();
    public final GoalSupervisor supervisor = new GoalSupervisor(new RotaAgent(new ModelGateway(model,
            new Price(0.10, 0.50, 0.01), 8_192, new Retry(3, Duration.ofMillis(1), Duration.ofMillis(2)))));

    /** When the script is over, the agent only talks. That is a turn without progress, not a claim. */
    public ScriptedAgent(String... turns) {
        Stream.of(turns).forEach(turn -> model.enqueue(request -> turn(turn)));
    }

    public GoalReport run(GoalContract contract, Rota start, Oversight oversight) {
        return run(contract, start, oversight, null);
    }

    public GoalReport run(GoalContract contract, Rota start, Oversight oversight, InjectedTurn injected) {
        return supervisor.run(new Run("test", 0.02, 20), contract, start, oversight, injected);
    }

    /** The messages of the n-th model call, from 1. */
    public List<Message> sent(int call) {
        return model.received().get(call - 1).messages();
    }

    /** {@code SUN-PM-AID=Dev} assigns, {@code -SUN-PM-AID} clears, {@code finish:done} claims. */
    public static ModelResponse turn(String calls) {
        List<ToolCall> parsed = Stream.of(calls.split("; ")).map(ScriptedAgent::call).toList();
        return new ModelResponse("scripted", "", "", parsed, FinishReason.TOOL_CALLS, new Usage(0, 50, 0, 0), 0, -1, 0);
    }

    private static ToolCall call(String text) {
        if (text.startsWith("finish:")) {
            return call("finish", "{\"summary\": \"" + text.substring(7) + "\"}");
        }
        if (text.startsWith("-")) {
            return call("clear", "{\"shift\": \"" + text.substring(1) + "\"}");
        }
        if (text.contains("=")) {
            String[] parts = text.split("=");
            return call("assign", "{\"shift\": \"" + parts[0] + "\", \"volunteer\": \"" + parts[1] + "\"}");
        }
        return call(text, "{}");
    }

    private static ToolCall call(String name, String arguments) {
        return ScriptedModel.toolCall(name, arguments).toolCalls().getFirst();
    }
}
