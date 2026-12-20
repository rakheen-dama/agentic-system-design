package com.agenticsystemdesign.goalmonitoring.agent;

import com.agenticsystemdesign.goalmonitoring.gateway.ToolCall;
import java.util.List;

/**
 * What one turn of the agent did.
 *
 * @param claim       what it said with {@code finish}, or null when it didn't call it. A string: it proves nothing
 * @param changes     what its tools did, such as {@code SUN-PM-AID=Dev} or {@code -SUN-PM-AID}
 * @param notes       what came to nothing: refused or impossible calls, or a turn without any
 * @param finishCalls the calls that still wait for an answer, which depends on the measurement
 */
public record AgentTurn(String claim, List<String> changes, List<String> notes, List<ToolCall> finishCalls) {

    public AgentTurn {
        changes = List.copyOf(changes);
        notes = List.copyOf(notes);
        finishCalls = List.copyOf(finishCalls);
    }

    static AgentTurn without(String reason) {
        return new AgentTurn(null, List.of(), List.of(reason), List.of());
    }

    public boolean claimed() {
        return claim != null;
    }
}
