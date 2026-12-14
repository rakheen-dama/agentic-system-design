package com.agenticsystemdesign.personalassistant.trace;

import com.agenticsystemdesign.personalassistant.gateway.ModelResponse.Usage;
import java.math.BigDecimal;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Where every model call and tool call is recorded, in the control database ({@code model_calls}, {@code tool_calls}):
 * counts, labels, times; never prompt text or arguments: they hold the user's private data. The benchmark reads
 * latency and cost from here; a failing task is read from here first.
 */
@Component
public class TraceLog {

    public record ModelCall(String budgetKey, String userId, String taskId, String step, String purpose,
                            String provider, String model, String status, Usage usage, double costUsd, long ttftMs,
                            long latencyMs) { }

    /** @param status ok | refused | invalid | error | awaiting_approval | skipped */
    public record ToolCallRecord(String userId, String taskId, int step, String callId, String tool, String status,
                                 long latencyMs, String detail) { }

    private final JdbcClient jdbc;

    TraceLog(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void modelCall(ModelCall c) {
        jdbc.sql("""
                        insert into model_calls (budget_key, user_id, task_id, step, purpose, provider, model, status,
                            input_tokens, cached_tokens, output_tokens, reasoning_tokens, cost_usd, ttft_ms, total_ms)
                        values (:budget, :user, :task, :step, :purpose, :provider, :model, :status,
                            :in, :cached, :out, :reasoning, :cost, :ttft, :total)""")
                .param("budget", c.budgetKey()).param("user", c.userId()).param("task", c.taskId())
                .param("step", c.step()).param("purpose", c.purpose())
                .param("provider", c.provider()).param("model", c.model()).param("status", c.status())
                .param("in", c.usage().inputTokens()).param("cached", c.usage().cachedInputTokens())
                .param("out", c.usage().outputTokens()).param("reasoning", c.usage().reasoningTokens())
                .param("cost", BigDecimal.valueOf(c.costUsd())).param("ttft", c.ttftMs())
                .param("total", c.latencyMs())
                .update();
    }

    public void toolCall(ToolCallRecord c) {
        jdbc.sql("""
                        insert into tool_calls (user_id, task_id, step, call_id, tool, status, latency_ms, detail)
                        values (:user, :task, :step, :call, :tool, :status, :latency, :detail)""")
                .param("user", c.userId()).param("task", c.taskId()).param("step", c.step())
                .param("call", c.callId()).param("tool", c.tool()).param("status", c.status())
                .param("latency", c.latencyMs()).param("detail", c.detail())
                .update();
    }
}
