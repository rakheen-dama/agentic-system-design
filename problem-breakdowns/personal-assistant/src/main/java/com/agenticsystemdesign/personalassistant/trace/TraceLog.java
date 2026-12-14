package com.agenticsystemdesign.personalassistant.trace;

import com.agenticsystemdesign.personalassistant.gateway.ModelResponse.Usage;

/**
 * Port: where every model call and tool call is recorded (counts, labels, times; never prompt text or arguments: they
 * hold the user's private data). The benchmark reads latency and cost from here; a failing task is read from here first.
 */
public interface TraceLog {

    record ModelCall(String budgetKey, String userId, String taskId, String step, String purpose, String provider,
                     String model, String status, Usage usage, double costUsd, long ttftMs, long latencyMs) { }

    /** @param status ok | refused | invalid | error | awaiting_approval | skipped */
    record ToolCallRecord(String userId, String taskId, int step, String callId, String tool, String status,
                          long latencyMs, String detail) { }

    void modelCall(ModelCall call);

    void toolCall(ToolCallRecord call);
}
