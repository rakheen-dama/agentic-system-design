package com.agenticsystemdesign.agentsandharnesses.trace;

import com.agenticsystemdesign.agentsandharnesses.contracts.Trace;
import com.agenticsystemdesign.agentsandharnesses.contracts.TraceEvent;
import com.agenticsystemdesign.agentsandharnesses.contracts.Usage;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The metering log on {@code trace_events}: one row per model or tool call, in the order recorded.
 *
 * <p>Guarantee: a recorded row is committed before {@link #record} returns and is never changed, so any process can
 * read back what a run's calls cost. Costs are rounded up to the column's scale, so a sum read back is never below
 * what was charged; the scale is far below a cent's fraction, so the sum is also what the budget counted (rows rounded
 * to the micro-dollar drifted by up to half of one per call: $0.000007 over a 14-call local run).
 */
@Component
public class JdbcTrace implements Trace {

    private static final int COST_SCALE = 12; // numeric(18, 12)

    private final JdbcClient jdbc;

    public JdbcTrace(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void record(TraceEvent e) {
        Usage u = e.usage() == null ? Usage.NONE : e.usage();
        jdbc.sql("""
                        insert into trace_events (run_id, kind, name, seq, attempt, status, latency_ms, input_tokens,
                                                  output_tokens, cached_tokens, cache_write_tokens, estimated_tokens,
                                                  cost_usd, detail)
                        values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(e.runId(), e.kind().name(), e.name(), e.seq(), e.attempt(), e.status(), u.latencyMs(),
                        u.inputTokens(), u.outputTokens(), u.cachedInputTokens(), u.cacheWriteTokens(),
                        u.estimatedInputTokens(),
                        BigDecimal.valueOf(e.costUsd()).setScale(COST_SCALE, RoundingMode.CEILING), e.detail())
                .update();
    }

    @Override
    public List<TraceEvent> events(String runId) {
        return jdbc.sql("""
                        select run_id, kind, name, seq, attempt, status, latency_ms, input_tokens, output_tokens,
                               cached_tokens, cache_write_tokens, estimated_tokens, cost_usd, detail
                        from trace_events where run_id = ? order by id""")
                .param(runId)
                .query((rs, n) -> new TraceEvent(rs.getString("run_id"), TraceEvent.Kind.valueOf(rs.getString("kind")),
                        rs.getString("name"), rs.getInt("seq"), rs.getInt("attempt"), rs.getString("status"),
                        new Usage(rs.getInt("input_tokens"), rs.getInt("output_tokens"), rs.getInt("cached_tokens"),
                                rs.getInt("cache_write_tokens"), rs.getInt("estimated_tokens"),
                                rs.getLong("latency_ms")),
                        rs.getBigDecimal("cost_usd").doubleValue(), rs.getString("detail")))
                .list();
    }
}
