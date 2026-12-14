package com.agenticsystemdesign.supportagent.trace;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The lesson's "look at traces first", read back: one case's model and tool calls with totals, and the cases that
 * cost the most input tokens. Where a turn's time goes (the model, or waiting on tools) and which cases grow their
 * context are the first questions to ask before changing a prompt or a model.
 */
@Component
class TraceReport {

    record ModelCallRow(long id, Integer turn, Integer step, String purpose, String route, String model,
                        String status, int inputTokens, int cachedTokens, int outputTokens, int reasoningTokens,
                        BigDecimal costUsd, Long ttftMs, long latencyMs) { }

    record ToolCallRow(long id, int turn, int step, String tool, String status, long latencyMs) { }

    /**
     * @param avgAgentTtftMs time to first token of the agent's own calls (what the customer waits for), or null
     * @param toolWaitShare  tool latency / (model latency + tool latency), or null with neither
     */
    record Totals(int modelCalls, int toolCalls, long inputTokens, long outputTokens, BigDecimal costUsd,
                  Double avgAgentTtftMs, Double toolWaitShare) {

        static Totals of(List<ModelCallRow> calls, List<ToolCallRow> tools) {
            long modelMs = calls.stream().mapToLong(ModelCallRow::latencyMs).sum();
            long toolMs = tools.stream().mapToLong(ToolCallRow::latencyMs).sum();
            var ttft = calls.stream().filter(c -> "agent".equals(c.purpose())).map(ModelCallRow::ttftMs)
                    .filter(Objects::nonNull).mapToLong(Long::longValue).average();
            return new Totals(calls.size(), tools.size(),
                    calls.stream().mapToLong(ModelCallRow::inputTokens).sum(),
                    calls.stream().mapToLong(ModelCallRow::outputTokens).sum(),
                    calls.stream().map(ModelCallRow::costUsd).reduce(BigDecimal.ZERO, BigDecimal::add),
                    ttft.isPresent() ? ttft.getAsDouble() : null,
                    modelMs + toolMs == 0 ? null : (double) toolMs / (modelMs + toolMs));
        }
    }

    record CaseTrace(String caseId, List<ModelCallRow> calls, List<ToolCallRow> tools, Totals totals) { }

    record CaseUsage(String caseId, int modelCalls, long inputTokens, long outputTokens, BigDecimal costUsd) { }

    private final JdbcClient jdbc;

    TraceReport(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    CaseTrace forCase(String caseId) {
        List<ModelCallRow> calls = jdbc.sql("select * from model_calls where case_id = :c order by id")
                .param("c", caseId)
                .query((rs, n) -> new ModelCallRow(rs.getLong("id"), rs.getObject("turn", Integer.class),
                        rs.getObject("step", Integer.class), rs.getString("purpose"), rs.getString("route"),
                        rs.getString("model"), rs.getString("status"), rs.getInt("input_tokens"),
                        rs.getInt("cached_tokens"), rs.getInt("output_tokens"), rs.getInt("reasoning_tokens"),
                        rs.getBigDecimal("cost_usd"), rs.getObject("ttft_ms", Long.class), rs.getLong("latency_ms")))
                .list();
        List<ToolCallRow> tools = jdbc.sql("select * from tool_calls where case_id = :c order by id")
                .param("c", caseId)
                .query((rs, n) -> new ToolCallRow(rs.getLong("id"), rs.getInt("turn"), rs.getInt("step"),
                        rs.getString("tool"), rs.getString("status"), rs.getLong("latency_ms")))
                .list();
        return new CaseTrace(caseId, calls, tools, Totals.of(calls, tools));
    }

    /** The cases with the most input tokens: where context grows, or loops run. */
    List<CaseUsage> top(int limit) {
        return jdbc.sql("""
                        select case_id, count(*) as calls, sum(input_tokens) as input, sum(output_tokens) as output,
                               sum(cost_usd) as cost
                        from model_calls where case_id is not null
                        group by case_id order by sum(input_tokens) desc limit :n""")
                .param("n", limit)
                .query((rs, n) -> new CaseUsage(rs.getString("case_id"), rs.getInt("calls"), rs.getLong("input"),
                        rs.getLong("output"), rs.getBigDecimal("cost")))
                .list();
    }
}
