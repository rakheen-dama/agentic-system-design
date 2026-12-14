package com.agenticsystemdesign.personalassistant.evals;

import com.agenticsystemdesign.personalassistant.cell.CellRegistry;
import com.agenticsystemdesign.personalassistant.evals.BenchmarkCase.Source;
import com.agenticsystemdesign.personalassistant.task.StoredMessage;
import com.agenticsystemdesign.personalassistant.task.Task;
import com.agenticsystemdesign.personalassistant.task.TaskStore;
import com.agenticsystemdesign.personalassistant.task.TaskStores;
import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Users' thumbs up and down, and the path from a thumbs-down to a benchmark case.
 *
 * <p>Guarantee: <b>only a failure a reviewer confirmed becomes a case, and its expected outcome is the reviewer's</b>.
 * A rating is a signal, not a verdict (a user may dislike a correct refusal), so feedback moves NEW -> CONFIRMED or
 * DISMISSED, and only CONFIRMED -> PROMOTED, each move one conditional UPDATE from the state it must be in. The
 * reviewer reads the task's messages and tool calls before deciding, and writes the case: its starting data, its
 * turns and the check for what was missed.
 *
 * <p>A user rates only their own tasks: the task is looked up in their own cell.
 */
@Component
public class FeedbackReview {

    public enum Rating { UP, DOWN }

    public enum Status { NEW, CONFIRMED, DISMISSED, PROMOTED }

    public record Feedback(long feedbackId, String userId, String taskId, Rating rating, String comment,
                           Status status, String reviewer, Instant createdAt) { }

    /** What the reviewer reads: the feedback, the task's history (messages, tool calls, results), its trace. */
    public record Review(Feedback feedback, String goal, List<StoredMessage> messages, List<ToolCallRow> toolCalls) { }

    public record ToolCallRow(int step, String callId, String tool, String status, long latencyMs, String detail) { }

    /** A move from a state the feedback isn't in (HTTP 409). */
    public static class ReviewConflictException extends RuntimeException {
        ReviewConflictException(String message) {
            super(message);
        }
    }

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final CellRegistry cells;
    private final TaskStores tasks;
    private final JsonMapper json;

    FeedbackReview(JdbcClient jdbc, TransactionTemplate tx, CellRegistry cells, TaskStores tasks, JsonMapper json) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.cells = cells;
        this.tasks = tasks;
        this.json = json;
    }

    /** @throws NoSuchElementException if the user has no such task */
    public Feedback submit(String userId, String taskId, Rating rating, String comment) {
        if (rating == null) {
            throw new IllegalArgumentException("rating is UP or DOWN");
        }
        tasks.of(cells.cell(userId)).find(taskId).orElseThrow(() -> new NoSuchElementException("no task " + taskId));
        return jdbc.sql("""
                        insert into feedback (user_id, task_id, rating, comment) values (:u, :t, :r, :c)
                        returning *""")
                .param("u", userId).param("t", taskId).param("r", rating.name()).param("c", comment)
                .query(Feedback.class).single();
    }

    public List<Feedback> list(Status status) {
        return jdbc.sql("select * from feedback where cast(:s as text) is null or status = :s order by feedback_id")
                .param("s", status == null ? null : status.name()).query(Feedback.class).list();
    }

    public Review review(long feedbackId) {
        Feedback f = get(feedbackId);
        TaskStore store = tasks.of(cells.cell(f.userId()));
        String goal = store.find(f.taskId()).map(Task::goal).orElse("");
        List<ToolCallRow> trace = jdbc.sql("""
                        select step, call_id, tool, status, latency_ms, detail from tool_calls
                        where user_id = :u and task_id = :t order by id""")
                .param("u", f.userId()).param("t", f.taskId())
                .query(ToolCallRow.class).list();
        return new Review(f, goal, store.history(f.taskId()), trace);
    }

    /** A thumbs-down the reviewer agrees was a failure. */
    public Feedback confirm(long feedbackId, String reviewer) {
        return move(feedbackId, Status.NEW, Status.CONFIRMED, reviewer, "and rating = 'DOWN'");
    }

    public Feedback dismiss(long feedbackId, String reviewer) {
        return move(feedbackId, Status.NEW, Status.DISMISSED, reviewer, "");
    }

    /**
     * Turns a confirmed failure into a benchmark case ({@code feedback-<id>}, source FEEDBACK), in one transaction
     * with the move to PROMOTED.
     */
    public BenchmarkCase promote(long feedbackId, String reviewer, BenchmarkCase draft) {
        if (draft.split() == null || draft.turns().isEmpty() || draft.expect().checksNothing()) {
            throw new IllegalArgumentException("a case needs a split, turns, and a check for what was missed");
        }
        // A case stays in every later run: one the grader can't read would break them all, so check it now (400).
        draft.expect().bookings().forEach(b -> gradable(b.day(), null));
        draft.expect().events().forEach(e -> gradable(e.day(), e.notBefore()));
        BenchmarkCase promoted = draft.as("feedback-" + feedbackId, Source.FEEDBACK);
        return tx.execute(s -> {
            move(feedbackId, Status.CONFIRMED, Status.PROMOTED, reviewer, "");
            jdbc.sql("""
                            insert into benchmark_cases (case_id, source, split, body, feedback_id)
                            values (:id, 'FEEDBACK', :split, cast(:body as jsonb), :f)""")
                    .param("id", promoted.id()).param("split", promoted.split().name())
                    .param("body", json.writeValueAsString(promoted)).param("f", feedbackId).update();
            return promoted;
        });
    }

    private static void gradable(String day, String notBefore) {
        try {
            if (day != null) {
                BenchmarkGrader.day(day, java.time.LocalDate.now());
            }
            if (notBefore != null) {
                java.time.LocalTime.parse(notBefore);
            }
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("a check's day must be FRIDAY, SATURDAY or an ISO date, and notBefore "
                    + "HH:mm: " + day + " / " + notBefore);
        }
    }

    private Feedback move(long feedbackId, Status from, Status to, String reviewer, String andWhere) {
        Optional<Feedback> moved = jdbc.sql("update feedback set status = :to, reviewer = :r"
                        + " where feedback_id = :id and status = :from " + andWhere + " returning *")
                .param("to", to.name()).param("r", reviewer).param("id", feedbackId).param("from", from.name())
                .query(Feedback.class).optional();
        return moved.orElseThrow(() -> new ReviewConflictException("feedback " + feedbackId + " is "
                + get(feedbackId).status() + (to == Status.CONFIRMED ? " (only a NEW thumbs-down is confirmed)"
                : "; it must be " + from + " to become " + to)));
    }

    private Feedback get(long feedbackId) {
        return jdbc.sql("select * from feedback where feedback_id = :id").param("id", feedbackId)
                .query(Feedback.class).optional()
                .orElseThrow(() -> new NoSuchElementException("no feedback " + feedbackId));
    }
}
