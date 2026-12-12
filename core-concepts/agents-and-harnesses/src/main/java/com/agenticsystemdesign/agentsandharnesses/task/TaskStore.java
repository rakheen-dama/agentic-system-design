package com.agenticsystemdesign.agentsandharnesses.task;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The tasks table: creating, claiming with a lease, renewing it, and every status change. Each write a worker
 * makes is fenced by its attempt number: {@code WHERE attempt = ?}, so a worker whose lease was taken over can't
 * overwrite the new worker's progress.
 */
@Component
public class TaskStore {

    private final JdbcClient db;

    public TaskStore(JdbcClient db) {
        this.db = db;
    }

    public void create(String id, String issueId, String requester, Audience audience, List<String> tools,
                       int maxTurns, double budgetUsd, Duration softDeadline, Duration hardDeadline) {
        db.sql("""
                insert into tasks (id, issue_id, requester, audience, tools, status, max_turns, budget_usd,
                                   soft_deadline_ms, hard_deadline_ms)
                values (?, ?, ?, ?, ?, 'QUEUED', ?, ?, ?, ?)""")
                .params(id, issueId, requester, audience.name(), String.join(",", tools), maxTurns, budgetUsd,
                        softDeadline.toMillis(), hardDeadline.toMillis())
                .update();
    }

    public Optional<Task> find(String id) {
        return db.sql("select * from tasks where id = ?").param(id).query(TaskStore::map).optional();
    }

    public Task get(String id) {
        return find(id).orElseThrow(() -> new java.util.NoSuchElementException("no task " + id));
    }

    public List<Task> recent(int limit) {
        return db.sql("select * from tasks order by created_at desc limit ?").param(limit).query(TaskStore::map).list();
    }

    /**
     * Claims the oldest queued task: one statement, so two workers can never claim the same task. SKIP LOCKED lets
     * them claim different tasks at the same time without waiting on each other.
     */
    public Optional<Task> claimNext(String worker, Duration lease) {
        return db.sql("""
                update tasks set status = 'RUNNING', lease_owner = ?, lease_until = now() + ?::interval,
                                 attempt = attempt + 1, updated_at = now()
                where id = (select id from tasks where status = 'QUEUED' order by created_at
                            for update skip locked limit 1)
                returning *""")
                .params(worker, interval(lease))
                .query(TaskStore::map).optional();
    }

    /** Claims one particular queued task (tests and the suite drive a single task through a chosen worker). */
    public Optional<Task> claim(String id, String worker, Duration lease) {
        return db.sql("""
                update tasks set status = 'RUNNING', lease_owner = ?, lease_until = now() + ?::interval,
                                 attempt = attempt + 1, updated_at = now()
                where id = ? and status = 'QUEUED'
                returning *""")
                .params(worker, interval(lease), id)
                .query(TaskStore::map).optional();
    }

    /**
     * Renews the lease, only while it is still current: an expired lease is never revived, even by a renewal that was
     * already on its way (found by review). False means the lease is lost.
     */
    public boolean heartbeat(String id, int attempt, Duration lease) {
        return db.sql("""
                update tasks set lease_until = now() + ?::interval
                where id = ? and attempt = ? and status = 'RUNNING' and lease_until > now()""")
                .params(interval(lease), id, attempt).update() == 1;
    }

    /**
     * Locks the task row for a write tool, and keeps the lease from running out while it works: the reaper waits for
     * the lock and then sees a current lease, so no other worker can take the task over mid-write (found by review:
     * a check before the write left a gap before the file was written). Call inside a transaction.
     *
     * @throws LeaseLostException if this attempt no longer holds the task
     */
    public void lockForWrite(String id, int attempt, Duration atLeast) {
        fenced(db.sql("""
                update tasks set lease_until = greatest(lease_until, now() + ?::interval)
                where id = ? and attempt = ? and status = 'RUNNING'""")
                .params(interval(atLeast), id, attempt).update(), id, attempt);
    }

    /**
     * The reaper's query: a RUNNING task whose lease has expired belongs to a worker that died (or hung), so it
     * goes back in the queue. A task WAITING_APPROVAL holds no lease and is never touched.
     */
    public List<String> requeueExpired() {
        return db.sql("""
                update tasks set status = 'QUEUED', lease_owner = null, lease_until = null, updated_at = now()
                where status = 'RUNNING' and lease_until < now()
                returning id""").query(String.class).list();
    }

    /** One model turn done: count it and add the active time since the last checkpoint. */
    public void recordTurn(String id, int attempt, long activeMsDelta) {
        fenced(db.sql("""
                update tasks set turns = turns + 1, active_ms = active_ms + ?, updated_at = now()
                where id = ? and attempt = ? and status = 'RUNNING'""")
                .params(activeMsDelta, id, attempt).update(), id, attempt);
    }

    public void addActiveTime(String id, int attempt, long activeMsDelta) {
        fenced(db.sql("""
                update tasks set active_ms = active_ms + ?, updated_at = now()
                where id = ? and attempt = ? and status = 'RUNNING'""")
                .params(activeMsDelta, id, attempt).update(), id, attempt);
    }

    public void markWrapUpSent(String id, int attempt) {
        fenced(db.sql("update tasks set wrap_up_sent = true where id = ? and attempt = ? and status = 'RUNNING'")
                .params(id, attempt).update(), id, attempt);
    }

    public void saveCompaction(String id, int attempt, int through, String note) {
        fenced(db.sql("""
                update tasks set compacted_through = ?, progress_note = ?
                where id = ? and attempt = ? and status = 'RUNNING'""")
                .params(through, note, id, attempt).update(), id, attempt);
    }

    /** Ends the run: DONE, INCOMPLETE or FAILED, with the reason and the report. Releases the lease. */
    public void finish(String id, int attempt, TaskStatus status, String stopReason, String report,
                       String verification) {
        fenced(db.sql("""
                update tasks set status = ?, stop_reason = ?, report = ?, verification = ?,
                                 lease_owner = null, lease_until = null, updated_at = now()
                where id = ? and attempt = ? and status = 'RUNNING'""")
                .params(status.name(), stopReason, report, verification, id, attempt).update(), id, attempt);
    }

    /** Waiting for a person: the task keeps nothing on any worker. */
    public void pauseForApproval(String id, int attempt) {
        fenced(db.sql("""
                update tasks set status = 'WAITING_APPROVAL', lease_owner = null, lease_until = null,
                                 updated_at = now()
                where id = ? and attempt = ? and status = 'RUNNING'""")
                .params(id, attempt).update(), id, attempt);
    }

    /** The person answered: any worker may pick the task up again. */
    public boolean resume(String id) {
        return db.sql("""
                update tasks set status = 'QUEUED', updated_at = now()
                where id = ? and status = 'WAITING_APPROVAL'""").param(id).update() == 1;
    }

    /** Spend so far, settled calls plus reservations still in flight, from the trace: the budget's ledger. */
    public double spentUsd(String id) {
        return db.sql("select coalesce(sum(cost_usd), 0) from trace_events where task_id = ? and kind = 'MODEL'")
                .param(id).query(Double.class).single();
    }

    private static void fenced(int rows, String id, int attempt) {
        if (rows != 1) {
            throw new LeaseLostException(id, attempt);
        }
    }

    private static String interval(Duration d) {
        return d.toMillis() + " milliseconds";
    }

    static Task map(ResultSet rs, int row) throws SQLException {
        String tools = rs.getString("tools");
        return new Task(rs.getString("id"), rs.getString("issue_id"), rs.getString("requester"),
                Audience.valueOf(rs.getString("audience")),
                tools.isBlank() ? List.of() : Arrays.asList(tools.split(",")),
                TaskStatus.valueOf(rs.getString("status")), rs.getString("verification"),
                rs.getString("stop_reason"), rs.getString("report"), rs.getInt("max_turns"),
                rs.getDouble("budget_usd"), rs.getLong("soft_deadline_ms"), rs.getLong("hard_deadline_ms"),
                rs.getInt("turns"), rs.getLong("active_ms"), rs.getBoolean("wrap_up_sent"),
                rs.getString("lease_owner"), instant(rs.getTimestamp("lease_until")), rs.getInt("attempt"),
                rs.getInt("compacted_through"), rs.getString("progress_note"),
                instant(rs.getTimestamp("created_at")));
    }

    private static Instant instant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }
}
