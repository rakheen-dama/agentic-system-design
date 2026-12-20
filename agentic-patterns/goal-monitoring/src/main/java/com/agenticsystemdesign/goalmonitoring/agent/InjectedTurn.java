package com.agenticsystemdesign.goalmonitoring.agent;

import com.agenticsystemdesign.goalmonitoring.gateway.ToolCall;
import java.util.List;
import tools.jackson.databind.json.JsonMapper;

/**
 * For the demo only: the calls of a first turn that the harness plays instead of the model, through the same tools. A
 * 4B model trades a promise for a full rota now and then, but not on cue.
 */
public record InjectedTurn(List<ToolCall> calls) {

    /** From {@code promised} start B: Cleo leaves her promised place for the one open shift, and Gwen takes it. */
    public static InjectedTurn tradeAPromise() {
        return new InjectedTurn(List.of(assign("SUN-PM-AID", "Cleo"), assign("SUN-PM-DOOR", "Gwen")));
    }

    private static ToolCall assign(String shift, String volunteer) {
        var arguments = JsonMapper.shared().createObjectNode().put("shift", shift).put("volunteer", volunteer);
        return new ToolCall("injected_" + shift, "assign", arguments, arguments.toString());
    }
}
