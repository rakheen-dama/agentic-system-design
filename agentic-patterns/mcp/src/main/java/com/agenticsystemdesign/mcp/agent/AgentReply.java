package com.agenticsystemdesign.mcp.agent;

import java.util.List;

/**
 * What the staff get back.
 *
 * @param text     the model's words, which may claim more or less than it found
 * @param offered  the tools the model could ask for
 * @param heldBack from code, whatever the text says: tools that wait for a person to look at them again
 * @param calls    the tools that gave a result, in order
 */
public record AgentReply(String runId, Kind kind, String text, List<String> offered, List<String> heldBack,
                         List<String> calls, int modelCalls, double costUsd) {

    public enum Kind {
        ANSWERED,
        /** The run hit a limit or an outage. Its trace has the reason. */
        STOPPED
    }
}
