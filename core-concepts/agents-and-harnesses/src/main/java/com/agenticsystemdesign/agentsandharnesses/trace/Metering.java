package com.agenticsystemdesign.agentsandharnesses.trace;

import com.agenticsystemdesign.agentsandharnesses.contracts.RunIds;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * What a run's model calls added up to, read back from {@code trace_events}: its own calls and its subagents'
 * ({@code <run>~investigate-<n>}), every try, failed ones at the worst case they were charged. The suite's report, the
 * live runs and {@code GET /runs/{id}/trace} all count from here, so every number traces back to recorded rows.
 */
@Component
public class Metering {

    /**
     * @param modelCalls       tries that returned a reply
     * @param failedCalls      tries that failed (charged at their worst case)
     * @param inputTokens      prompt tokens, cache reads and writes included
     * @param cachedTokens     prompt tokens read from the provider's prefix cache
     * @param cacheWriteTokens prompt tokens written to it
     * @param modelLatencyMs   wall time spent in model calls
     */
    public record Totals(int modelCalls, int failedCalls, long inputTokens, long outputTokens, long cachedTokens,
                         long cacheWriteTokens, double costUsd, long modelLatencyMs) {
    }

    private final JdbcClient jdbc;

    public Metering(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Totals totals(String runId) {
        return jdbc.sql("""
                        select count(*) filter (where status = 'ok')   as calls,
                               count(*) filter (where status <> 'ok')  as failed,
                               coalesce(sum(input_tokens), 0)          as input,
                               coalesce(sum(output_tokens), 0)         as output,
                               coalesce(sum(cached_tokens), 0)         as cached,
                               coalesce(sum(cache_write_tokens), 0)    as cache_write,
                               coalesce(sum(cost_usd), 0)              as cost,
                               coalesce(sum(latency_ms), 0)            as latency
                        from trace_events
                        where kind = 'MODEL_CALL' and (run_id = :run or starts_with(run_id, :subagents))""")
                .param("run", runId)
                .param("subagents", runId + RunIds.SUBAGENT_MARK)
                .query((rs, n) -> new Totals(rs.getInt("calls"), rs.getInt("failed"), rs.getLong("input"),
                        rs.getLong("output"), rs.getLong("cached"), rs.getLong("cache_write"),
                        rs.getBigDecimal("cost").doubleValue(), rs.getLong("latency")))
                .single();
    }
}
