package com.agenticsystemdesign.agentsandharnesses.approval;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.gateway.Message;
import com.agenticsystemdesign.agentsandharnesses.agent.Verifier;
import com.agenticsystemdesign.agentsandharnesses.task.LeaseLostException;
import com.agenticsystemdesign.agentsandharnesses.task.RunLog;
import com.agenticsystemdesign.agentsandharnesses.task.TaskStore;
import com.agenticsystemdesign.agentsandharnesses.task.Workspaces;
import com.agenticsystemdesign.agentsandharnesses.tools.PermissionDeniedException;
import com.agenticsystemdesign.agentsandharnesses.tools.ToolContext;
import com.agenticsystemdesign.agentsandharnesses.tools.ToolException;
import com.agenticsystemdesign.agentsandharnesses.tools.ToolResult;
import com.agenticsystemdesign.agentsandharnesses.trace.Trace;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Publishing is the one action that leaves the workspace, so a person decides. The gate:
 * <ol>
 *   <li>checks the destination against an allow-list (a system policy: the model can't name its own);</li>
 *   <li>saves the proposal: the diff, the destination, the harness's own test run (the original tests against the
 *       agent's source) and a fingerprint of destination plus diff. The task then pauses, which frees the worker
 *       (a person may take minutes or days);</li>
 *   <li>takes the decision: only for a paused task, only from a maintainer, only on the fingerprint they saw;</li>
 *   <li>when a worker picks the task up again, recomputes the fingerprint from the workspace as it is now. Same:
 *       publish. Different: nothing is published, and a new proposal is raised.</li>
 * </ol>
 * Every write a worker makes here is fenced like the run log (the task row locked, the attempt checked), and the
 * outcome and the message telling the model about it commit together: a worker that dies in between leaves
 * neither, so the next one acts on the decision again instead of publishing twice or leaving the model unaware.
 */
@Component
public class ApprovalGate {

    private final JdbcClient db;
    private final TransactionTemplate tx;
    private final Workspaces workspaces;
    private final Verifier verifier;
    private final TaskStore tasks;
    private final RunLog runLog;
    private final Trace trace;
    private final List<String> allowedDestinations;
    private final List<String> maintainers;

    public ApprovalGate(JdbcClient db, TransactionTemplate tx, Workspaces workspaces, Verifier verifier,
                        TaskStore tasks, RunLog runLog, Trace trace, AgentProperties props) {
        this.db = db;
        this.tx = tx;
        this.workspaces = workspaces;
        this.verifier = verifier;
        this.tasks = tasks;
        this.runLog = runLog;
        this.trace = trace;
        this.allowedDestinations = props.publish().allowedDestinations();
        this.maintainers = props.maintainers();
    }

    /** publish_fix: save a proposal and pause the run. */
    public ToolResult propose(ToolContext ctx, String destination, String summary) {
        if (!allowedDestinations.contains(destination)) {
            throw new PermissionDeniedException("'" + destination + "' is not a destination this harness publishes "
                    + "to. Allowed: " + String.join(", ", allowedDestinations) + ".");
        }
        Draft draft = draft(ctx, destination, summary);
        long id = tx.execute(s -> {
            fence(ctx);
            return insert(draft);
        });
        Approval a = find(id).orElseThrow();
        // The model gets the verdict only. The detail (for the approver) quotes what the agent's code printed, and
        // that code could have read the hidden cases' inputs at run time (found by a security review).
        String verdict = a.tests().contains(":") ? a.tests().substring(0, a.tests().indexOf(':')) : a.tests();
        return new ToolResult("Proposal " + a.ref() + " saved (" + changedFiles(a.diff()) + "). Harness check: "
                + verdict + ". The run now pauses until a maintainer approves or rejects it; you will be told "
                + "the outcome.", ToolResult.Outcome.OK, ToolResult.Signal.PAUSE);
    }

    /** What a proposal will say, worked out before any transaction (the test run takes seconds). */
    private record Draft(String taskId, String destination, String summary, String diff, String tests,
                         String fingerprint) { }

    private Draft draft(ToolContext ctx, String destination, String summary) {
        String diff = workspaces.diff(ctx.task().id());
        if (diff.isBlank()) {
            throw new ToolException("Nothing to publish: the workspace has no changes.");
        }
        // The run's remaining time bounds this check too (found by review); hidden cases are only ever numbered.
        var check = verifier.checkCases(ctx);
        String testLine = check.status() + ": " + check.detail();
        return new Draft(ctx.task().id(), destination, summary, diff, testLine, fingerprint(destination, diff));
    }

    /** Inside a transaction: supersede any open proposal, insert this one. */
    private long insert(Draft d) {
        db.sql("update approvals set status = 'STALE' where task_id = ? and status = 'PENDING'").param(d.taskId())
                .update();
        return db.sql("""
                insert into approvals (task_id, destination, summary, diff, tests, fingerprint, status)
                values (?, ?, ?, ?, ?, ?, 'PENDING') returning id""")
                .params(d.taskId(), d.destination(), d.summary(), d.diff(), d.tests(), d.fingerprint())
                .query(Long.class).single();
    }

    /** Locks the task row and checks this worker still holds it, as RunLog.append does. */
    private void fence(ToolContext ctx) {
        Integer attempt = db.sql("select attempt from tasks where id = ? and status = 'RUNNING' for update")
                .param(ctx.task().id()).query(Integer.class).optional().orElse(null);
        if (attempt == null || attempt != ctx.scope().attempt()) {
            throw new LeaseLostException(ctx.task().id(), ctx.scope().attempt());
        }
    }

    public sealed interface Decision {
        record Accepted(Approval approval) implements Decision { }
        record Refused(String reason) implements Decision { }
    }

    /**
     * A person's answer. The task must be paused (a decision taken while the run is still saving its proposal would
     * find no paused task to wake: found by code review), the approver must be a maintainer, and an approval must
     * name the fingerprint they were shown.
     */
    public Decision decide(String taskId, boolean approve, String fingerprint, String by, String note) {
        if (!maintainers.contains(by)) {
            return new Decision.Refused(by + " is not a maintainer and can't approve publishing");
        }
        Optional<Approval> pending = pending(taskId);
        if (pending.isEmpty()) {
            return new Decision.Refused("task " + taskId + " has no proposal waiting for a decision");
        }
        Approval a = pending.get();
        if (approve && !a.fingerprint().equals(fingerprint)) {
            return new Decision.Refused("fingerprint mismatch: " + a.ref() + " is " + a.fingerprint()
                    + "; review it again and approve that one");
        }
        Boolean done = tx.execute(s -> {
            String status = db.sql("select status from tasks where id = ? for update").param(taskId)
                    .query(String.class).single();
            if (!status.equals("WAITING_APPROVAL")) {
                return false;
            }
            int decided = db.sql("""
                    update approvals set status = ?, decided_by = ?, note = ?, decided_at = now()
                    where id = ? and status = 'PENDING'""")
                    .params(approve ? "APPROVED" : "REJECTED", by, note, a.id()).update();
            if (decided != 1) {
                return false; // superseded between our read and the lock: decide on the new one
            }
            tasks.resume(taskId);
            return true;
        });
        if (!Boolean.TRUE.equals(done)) {
            return new Decision.Refused("task " + taskId + " has not paused yet, or " + a.ref() + " was replaced; "
                    + "check the pending proposal and try again");
        }
        return new Decision.Accepted(find(a.id()).orElseThrow());
    }

    /**
     * Called by the loop before its first model call on a resumed task. Acts on a decision, if there is one, and
     * appends what happened to the run log in the same transaction. Returns whether the run must pause again.
     */
    public Optional<Boolean> onResume(ToolContext ctx) {
        String taskId = ctx.task().id();
        Optional<Approval> decided = db.sql("""
                select * from approvals where task_id = ? and status in ('APPROVED', 'REJECTED')""")
                .param(taskId).query(ApprovalGate::map).optional();
        if (decided.isEmpty()) {
            // A proposal saved just before the last worker died, with no decision yet: still waiting (found by
            // review: the run would otherwise carry on past its own pause).
            return pending(taskId).isPresent() ? Optional.of(true) : Optional.empty();
        }
        Approval a = decided.get();
        if (a.status().equals("REJECTED")) {
            tx.executeWithoutResult(s -> {
                fence(ctx);
                setStatus(a.id(), "DECLINED");
                runLog.append(ctx.scope(), List.of(Message.user("Proposal " + a.ref() + " was rejected by "
                        + a.decidedBy() + (a.note() == null ? "" : ": " + a.note()) + ". Nothing was published. Do "
                        + "not publish again; finish the task and explain.")));
            });
            trace.event(ctx.scope(), "approval-rejected", a.ref() + " by " + a.decidedBy());
            return Optional.of(false);
        }
        String diffNow = workspaces.diff(taskId);
        String now = fingerprint(a.destination(), diffNow);
        if (diffNow.isBlank()) {
            // Someone reverted every change while the proposal waited: nothing to publish, nothing to re-ask.
            tx.executeWithoutResult(s -> {
                fence(ctx);
                setStatus(a.id(), "STALE");
                runLog.append(ctx.scope(), List.of(Message.user("The workspace has no changes any more (they were "
                        + "reverted after " + a.ref() + " was approved), so nothing was published. Finish the task "
                        + "and explain.")));
            });
            trace.event(ctx.scope(), "approval-stale", a.ref() + ": the workspace no longer has any changes");
            return Optional.of(false);
        }
        if (!now.equals(a.fingerprint())) {
            Draft fresh = draft(ctx, a.destination(), a.summary());
            long id = tx.execute(s -> {
                fence(ctx);
                setStatus(a.id(), "STALE");
                long newId = insert(fresh);
                runLog.append(ctx.scope(), List.of(Message.user("The workspace changed after " + a.ref()
                        + " was approved, so nothing was published. A new proposal P-" + newId + " is waiting for "
                        + "approval.")));
                return newId;
            });
            trace.event(ctx.scope(), "approval-stale", a.ref() + " approved " + a.fingerprint().substring(0, 12)
                    + " but the workspace is now " + now.substring(0, 12) + "; raised P-" + id);
            return Optional.of(true);
        }
        long change = tx.execute(s -> {
            fence(ctx);
            setStatus(a.id(), "PUBLISHED");
            long c = db.sql("""
                    insert into published_changes (task_id, approval_id, destination, diff, fingerprint)
                    values (?, ?, ?, ?, ?) returning id""")
                    .params(taskId, a.id(), a.destination(), a.diff(), a.fingerprint()).query(Long.class).single();
            runLog.append(ctx.scope(), List.of(Message.user(a.decidedBy() + " approved " + a.ref() + ". It was "
                    + "published to " + a.destination() + " as change C-" + c + ". Now call finish_task.")));
            return c;
        });
        trace.event(ctx.scope(), "published", a.ref() + " approved by " + a.decidedBy() + " -> " + a.destination()
                + " as C-" + change);
        return Optional.of(false);
    }

    /**
     * If this task published a change, and the workspace no longer matches it, what differs. A verdict on the
     * workspace is only a verdict on the published change while the two are the same.
     */
    public Optional<String> driftSincePublished(String taskId) {
        return db.sql("""
                select 'C-' || id, destination, fingerprint from published_changes where task_id = ?
                order by id desc limit 1""").param(taskId)
                .query((rs, n) -> new String[] {rs.getString(1), rs.getString(2), rs.getString(3)}).optional()
                .filter(p -> !fingerprint(p[1], workspaces.diff(taskId)).equals(p[2]))
                .map(p -> "the workspace no longer matches " + p[0] + ", which was published");
    }

    public Optional<Approval> pending(String taskId) {
        return db.sql("select * from approvals where task_id = ? and status = 'PENDING'").param(taskId)
                .query(ApprovalGate::map).optional();
    }

    public List<Approval> all(String taskId) {
        return db.sql("select * from approvals where task_id = ? order by id").param(taskId)
                .query(ApprovalGate::map).list();
    }

    public List<String> published(String taskId) {
        return db.sql("select 'C-' || id || ' -> ' || destination from published_changes where task_id = ? order by id")
                .param(taskId).query(String.class).list();
    }

    private Optional<Approval> find(long id) {
        return db.sql("select * from approvals where id = ?").param(id).query(ApprovalGate::map).optional();
    }

    private void setStatus(long id, String status) {
        db.sql("update approvals set status = ? where id = ?").params(status, id).update();
    }

    static String fingerprint(String destination, String diff) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest((destination + "\n" + diff).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String changedFiles(String diff) {
        List<String> files = diff.lines().filter(l -> l.startsWith("+++ b/workspace/"))
                .map(l -> l.substring("+++ b/workspace/".length())).toList();
        return files.isEmpty() ? "changes" : "changes " + String.join(", ", files);
    }

    private static Approval map(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new Approval(rs.getLong("id"), rs.getString("task_id"), rs.getString("destination"),
                rs.getString("summary"), rs.getString("diff"), rs.getString("tests"), rs.getString("fingerprint"),
                rs.getString("status"), rs.getString("decided_by"), rs.getString("note"),
                rs.getTimestamp("created_at").toInstant());
    }
}
