package com.agenticsystemdesign.personalassistant.trace;

import java.math.BigDecimal;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The trace in the control database: {@code model_calls} and {@code tool_calls}. */
@Component
class JdbcTraceLog implements TraceLog {

    private final JdbcClient jdbc;

    JdbcTraceLog(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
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

    @Override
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
