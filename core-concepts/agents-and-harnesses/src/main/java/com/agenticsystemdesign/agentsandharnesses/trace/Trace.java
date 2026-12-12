package com.agenticsystemdesign.agentsandharnesses.trace;

import com.agenticsystemdesign.agentsandharnesses.gateway.CallObserver;
import com.agenticsystemdesign.agentsandharnesses.gateway.ModelRequest;
import com.agenticsystemdesign.agentsandharnesses.gateway.ModelResponse;
import com.agenticsystemdesign.agentsandharnesses.gateway.RunScope;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * What happened in a run, call by call: each model call (tokens, cached tokens, cost, latency), each tool call
 * (duration, outcome, which attempt of a retry) and each harness event (claimed, wrap-up, paused, verified). When a
 * run goes wrong, the conversation says what the model asked for; the trace says what actually happened. It is
 * also the budget's durable ledger: spend is the sum of MODEL rows.
 */
@Component
public class Trace implements CallObserver {

    private final JdbcClient db;

    public Trace(JdbcClient db) {
        this.db = db;
    }

    public record Event(long id, int attempt, String worker, String agent, String kind, String name,
                        Instant startedAt, long durationMs, int inputTokens, int cachedTokens, int outputTokens,
                        double costUsd, String outcome, String detail) { }

    @Override
    public void onCall(ModelRequest request, ModelResponse r, Instant startedAt, int estimatedInputTokens) {
        var u = r.usage();
        insert(request.scope(), "MODEL", request.purpose(), startedAt,
                Duration.between(startedAt, Instant.now()).toMillis(), u.inputTokens(), u.cachedInputTokens(),
                u.outputTokens(), r.costUsd(), r.toolCalls().isEmpty() ? "ANSWER" : "TOOL_CALLS",
                r.toolCalls().isEmpty() ? null
                        : String.join(", ", r.toolCalls().stream().map(c -> c.name()).toList()),
                estimatedInputTokens);
    }

    /**
     * Real input tokens over estimated, on this task's latest main-agent call (1.0 if there is none yet). The
     * estimate errs high on purpose (punctuation counts as a token each); a decision that should track the real
     * size, like when to compact, scales the estimate by this.
     */
    public double calibration(String taskId) {
        return db.sql("""
                select input_tokens::float / estimated_tokens from trace_events
                where task_id = ? and kind = 'MODEL' and agent = 'main' and input_tokens > 0 and estimated_tokens > 0
                order by id desc limit 1""").param(taskId).query(Double.class).optional()
                .map(r -> Math.max(0.3, Math.min(1.5, r))).orElse(1.0);
    }

    public void tool(RunScope scope, String name, Instant startedAt, long ms, String outcome, String detail) {
        insert(scope, "TOOL", name, startedAt, ms, 0, 0, 0, 0, outcome, detail, 0);
    }

    public void event(RunScope scope, String name, String detail) {
        insert(scope, "EVENT", name, Instant.now(), 0, 0, 0, 0, 0, "OK", detail, 0);
    }

    private void insert(RunScope s, String kind, String name, Instant startedAt, long ms, int in, int cached,
                        int out, double cost, String outcome, String detail, int estimated) {
        db.sql("""
                insert into trace_events (task_id, attempt, worker, agent, kind, name, started_at, duration_ms,
                                          input_tokens, cached_tokens, output_tokens, cost_usd, outcome, detail,
                                          estimated_tokens)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(s.taskId(), s.attempt(), s.worker(), s.agent(), kind, name, Timestamp.from(startedAt), ms,
                        in, cached, out, cost, outcome, detail == null ? null : clip(detail), estimated)
                .update();
    }

    public List<Event> events(String taskId) {
        return db.sql("select * from trace_events where task_id = ? order by id").param(taskId)
                .query((rs, row) -> new Event(rs.getLong("id"), rs.getInt("attempt"), rs.getString("worker"),
                        rs.getString("agent"), rs.getString("kind"), rs.getString("name"),
                        rs.getTimestamp("started_at").toInstant(), rs.getLong("duration_ms"),
                        rs.getInt("input_tokens"), rs.getInt("cached_tokens"), rs.getInt("output_tokens"),
                        rs.getDouble("cost_usd"), rs.getString("outcome"), rs.getString("detail")))
                .list();
    }

    /** Totals for one task: where the time and money went. */
    public record Summary(int modelCalls, int toolCalls, long modelMs, long toolMs, long inputTokens,
                          long cachedTokens, long outputTokens, double costUsd, int deniedCalls, int retries,
                          int workers) { }

    public Summary summary(String taskId) {
        List<Event> events = events(taskId);
        var model = events.stream().filter(e -> e.kind().equals("MODEL")).toList();
        var tools = events.stream().filter(e -> e.kind().equals("TOOL")).toList();
        return new Summary(model.size(), tools.size(),
                model.stream().mapToLong(Event::durationMs).sum(), tools.stream().mapToLong(Event::durationMs).sum(),
                model.stream().mapToLong(Event::inputTokens).sum(), model.stream().mapToLong(Event::cachedTokens).sum(),
                model.stream().mapToLong(Event::outputTokens).sum(), model.stream().mapToDouble(Event::costUsd).sum(),
                (int) tools.stream().filter(e -> e.outcome().equals("DENIED")).count(),
                (int) tools.stream().filter(e -> e.outcome().equals("RETRY")).count(),
                (int) events.stream().filter(e -> !e.agent().equals("harness")).map(Event::worker).distinct().count());
    }

    private static String clip(String s) {
        return s.length() <= 600 ? s : s.substring(0, 600) + "...";
    }
}
