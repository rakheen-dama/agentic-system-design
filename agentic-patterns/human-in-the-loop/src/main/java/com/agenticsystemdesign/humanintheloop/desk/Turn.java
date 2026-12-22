package com.agenticsystemdesign.humanintheloop.desk;

import java.util.List;
import java.util.Map;

/**
 * What one model call came to. Exactly one of these is there: calls, a reply, an error the model should read, or the
 * reason why the run can't go on. Text and numbers only, because it becomes part of the workflow's history.
 */
public record Turn(List<Call> calls, String reply, String error, String stopped) {

    /**
     * A tool the model asked for: a proposal, if it can be read.
     *
     * @param arguments as the model wrote them, to show them to it again
     * @param params    without {@code why}; null when the arguments aren't a JSON object
     */
    public record Call(String id, String tool, String arguments, Map<String, String> params, String why,
                       String error) { }

    /** A turn and what the agent was told: one result per call, or one for a turn that couldn't be read. */
    public record Told(Turn turn, List<String> results) { }

    public static Turn of(List<Call> calls) { return new Turn(calls, null, null, null); }

    public static Turn reply(String text) { return new Turn(List.of(), text, null, null); }

    public static Turn error(String text) { return new Turn(List.of(), null, text, null); }

    public static Turn stopped(String reason) { return new Turn(List.of(), null, null, reason); }
}
