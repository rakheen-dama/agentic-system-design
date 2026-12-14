package com.agenticsystemdesign.supportagent.trace;

import com.agenticsystemdesign.supportagent.gateway.ModelResponse.Usage;

/**
 * Port: where every model call and tool call is recorded (counts, labels, times; never prompt text). The lesson's
 * "look at traces first": which cases use the most calls and tokens, how much of a turn is spent waiting on tools.
 */
public interface TraceLog {

    record ModelCall(String budgetKey, String caseId, int turn, int step, String purpose, String route,
                     String provider, String model, String status, Usage usage, double costUsd, long ttftMs,
                     long latencyMs) { }

    record ToolCallRecord(String caseId, int turn, int step, String tool, String status, long latencyMs) { }

    void modelCall(ModelCall call);

    void toolCall(ToolCallRecord call);
}
