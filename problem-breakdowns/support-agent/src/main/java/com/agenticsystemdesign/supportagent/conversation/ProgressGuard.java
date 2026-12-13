package com.agenticsystemdesign.supportagent.conversation;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/**
 * Watches one AI turn for the two ways a loop goes nowhere: asking for the same thing again (the same tool with the
 * same arguments), and failing again (garbled or refused calls). Pure; one instance per turn, in workflow state.
 *
 * <p>Guarantee: a turn can't spin. The same call at {@code nudgeAt} gets a nudge for the next step; at {@code stopAt}
 * the harness hands the case to a person. {@code repairLimit} failed calls in a row also hand off. Arguments are
 * compared as JSON values, so {@code {"a":1,"b":2}} and {@code { "b": 2, "a": 1 }} are the same request.
 */
public final class ProgressGuard {

    public enum Signal { CONTINUE, NUDGE, STOP }

    private final int nudgeAt;
    private final int stopAt;
    private final int repairLimit;
    private final Map<List<Object>, Integer> seen = new HashMap<>();
    private int failuresInRow;

    public ProgressGuard(int nudgeAt, int stopAt, int repairLimit) {
        this.nudgeAt = nudgeAt;
        this.stopAt = stopAt;
        this.repairLimit = repairLimit;
    }

    /** Counts this call among the turn's calls. */
    public Signal call(String tool, String argumentsJson) {
        JsonNode args = ToolGate.parse(argumentsJson);
        List<Object> key = List.of(tool, args != null ? args : String.valueOf(argumentsJson));
        int times = seen.merge(key, 1, Integer::sum);
        if (times >= stopAt) {
            return Signal.STOP;
        }
        return times == nudgeAt ? Signal.NUDGE : Signal.CONTINUE;
    }

    /** A call failed (or the provider couldn't parse one). True when the repair limit is reached: stop. */
    public boolean failed() {
        return ++failuresInRow >= repairLimit;
    }

    public void succeeded() {
        failuresInRow = 0;
    }
}
