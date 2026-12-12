package com.agenticsystemdesign.agentsandharnesses.trace;

import com.agenticsystemdesign.agentsandharnesses.gateway.BudgetExceededException;
import com.agenticsystemdesign.agentsandharnesses.gateway.ModelRequest;
import com.agenticsystemdesign.agentsandharnesses.gateway.ModelResponse;
import com.agenticsystemdesign.agentsandharnesses.gateway.RunScope;
import com.agenticsystemdesign.agentsandharnesses.gateway.SpendLedger;
import com.agenticsystemdesign.agentsandharnesses.task.LeaseLostException;
import com.agenticsystemdesign.agentsandharnesses.task.TaskStore;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * What happened in a run, call by call: each model call (tokens, cached tokens, cost, latency), each tool call
 * (duration, outcome, which attempt of a retry) and each harness event (claimed, wrap-up, paused, verified). When a
 * run goes wrong, the conversation says what the model asked for; the trace says what actually happened. It is
 * also the budget's durable ledger (SpendLedger): a MODEL row is written as a worst-case reservation before the call
 * and settled after it, so spend is the sum of MODEL rows.
 */
@Component
public class Trace implements SpendLedger {

    private final JdbcClient db;
    private final TransactionTemplate tx;
    private final TaskStore tasks;

    public Trace(JdbcClient db, TransactionTemplate tx, TaskStore tasks) {
        this.db = db;
        this.tx = tx;
        this.tasks = tasks;
    }

    public record Event(long id, int attempt, String worker, String agent, String kind, String name,
                        Instant startedAt, long durationMs, int inputTokens, int cachedTokens, int outputTokens,
                        double costUsd, String outcome, String detail) { }

    @Override
    public long reserve(ModelRequest request, double worstCaseUsd) {
        RunScope s = request.scope();
        return tx.execute(status -> {
            // Lock the task row: two workers (a live one and one that lost its lease) can't both see room.
            var row = db.sql("select budget_usd, attempt, status from tasks where id = ? for update")
                    .param(s.taskId()).query((rs, n) -> new Object[] {rs.getDouble(1), rs.getInt(2), rs.getString(3)})
                    .optional().orElseThrow(() -> new LeaseLostException(s.taskId(), s.attempt()));
            if ((int) row[1] != s.attempt() || !"RUNNING".equals(row[2])) {
                throw new LeaseLostException(s.taskId(), s.attempt()); // no new spending by a worker that lost the task
            }
            double cap = (double) row[0];
            double committed = tasks.spentUsd(s.taskId());
            if (committed + worstCaseUsd > cap) {
                throw new BudgetExceededException(s.taskId(), committed, worstCaseUsd, cap);
            }
            return db.sql("""
                    insert into trace_events (task_id, attempt, worker, agent, kind, name, started_at, duration_ms,
                                              cost_usd, outcome, detail)
                    values (?, ?, ?, ?, 'MODEL', ?, now(), 0, ?, 'IN_FLIGHT', 'reserved worst case')
                    returning id""")
                    .params(s.taskId(), s.attempt(), s.worker(), s.agent(), request.purpose(), worstCaseUsd)
                    .query(Long.class).single();
        });
    }

    @Override
    public void settle(long reservation, ModelRequest request, ModelResponse r, Instant startedAt,
                       int estimatedInputTokens) {
        var u = r.usage();
        db.sql("""
                update trace_events set started_at = ?, duration_ms = ?, input_tokens = ?, cached_tokens = ?,
                                        output_tokens = ?, cost_usd = ?, outcome = ?, detail = ?, estimated_tokens = ?
                where id = ?""")
                .params(Timestamp.from(startedAt), Duration.between(startedAt, Instant.now()).toMillis(),
                        u.inputTokens(), u.cachedInputTokens(), u.outputTokens(), r.costUsd(),
                        r.toolCalls().isEmpty() ? "ANSWER" : "TOOL_CALLS",
                        r.toolCalls().isEmpty() ? null
                                : String.join(", ", r.toolCalls().stream().map(c -> c.name()).toList()),
                        estimatedInputTokens, reservation)
                .update();
    }

    @Override
    public void release(long reservation, double chargeUsd, String why) {
        db.sql("update trace_events set cost_usd = ?, outcome = 'FAILED', detail = ? where id = ?")
                .params(chargeUsd, why == null ? null : clip(why), reservation).update();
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
