package com.agenticsystemdesign.supportagent.trace;

import java.math.BigDecimal;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The trace in Postgres: {@code model_calls} and {@code tool_calls}. */
@Component
class JdbcTraceLog implements TraceLog {

    private final JdbcClient jdbc;

    JdbcTraceLog(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void modelCall(ModelCall c) {
        jdbc.sql("""
                        insert into model_calls (budget_key, case_id, turn, step, purpose, route, provider, model, status,
                            input_tokens, cached_tokens, output_tokens, reasoning_tokens, cost_usd, ttft_ms, latency_ms)
                        values (:budget, :case, :turn, :step, :purpose, :route, :provider, :model, :status,
                            :in, :cached, :out, :reasoning, :cost, :ttft, :latency)""")
                .param("budget", c.budgetKey()).param("case", c.caseId()).param("turn", c.turn())
                .param("step", c.step()).param("purpose", c.purpose()).param("route", c.route())
                .param("provider", c.provider()).param("model", c.model()).param("status", c.status())
                .param("in", c.usage().inputTokens()).param("cached", c.usage().cachedInputTokens())
                .param("out", c.usage().outputTokens()).param("reasoning", c.usage().reasoningTokens())
                .param("cost", BigDecimal.valueOf(c.costUsd())).param("ttft", c.ttftMs() < 0 ? null : c.ttftMs())
                .param("latency", c.latencyMs())
                .update();
    }

    @Override
    public void toolCall(ToolCallRecord c) {
        jdbc.sql("""
                        insert into tool_calls (case_id, turn, step, tool, status, latency_ms)
                        values (:case, :turn, :step, :tool, :status, :latency)""")
                .param("case", c.caseId()).param("turn", c.turn()).param("step", c.step()).param("tool", c.tool())
                .param("status", c.status()).param("latency", c.latencyMs())
                .update();
    }
}
