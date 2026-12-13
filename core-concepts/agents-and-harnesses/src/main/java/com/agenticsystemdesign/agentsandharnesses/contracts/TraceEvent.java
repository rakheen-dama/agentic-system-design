package com.agenticsystemdesign.agentsandharnesses.contracts;

/**
 * One metered call. Temporal's history is the execution trace; these rows are what each call cost, so every cost
 * number and verdict in a report traces back to recorded runs.
 *
 * @param name    the model tag or the tool name
 * @param seq     run-record seq, if the call has one, else -1
 * @param attempt the activity attempt
 * @param status  ok, error, refused, failed...
 * @param usage   tokens for model calls, {@link Usage#NONE} for the rest
 * @param detail  a short line (never secrets or full prompts)
 */
public record TraceEvent(String runId, Kind kind, String name, int seq, int attempt, String status, Usage usage,
                         double costUsd, String detail) {

    public enum Kind { MODEL_CALL, TOOL_CALL, VERIFY, PUBLISH, NOTE }
}
