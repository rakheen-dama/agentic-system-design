package com.agenticsystemdesign.personalassistant.broker;

import static com.agenticsystemdesign.personalassistant.broker.ActionStatus.APPROVED;
import static com.agenticsystemdesign.personalassistant.broker.ActionStatus.AWAITING_APPROVAL;
import static com.agenticsystemdesign.personalassistant.broker.ActionStatus.DONE;
import static com.agenticsystemdesign.personalassistant.broker.ActionStatus.EXECUTING;
import static com.agenticsystemdesign.personalassistant.broker.ActionStatus.REJECTED;
import static com.agenticsystemdesign.personalassistant.broker.ActionStatus.UNKNOWN;
import static com.agenticsystemdesign.personalassistant.broker.ActionStatus.VOIDED;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * The broker's actions in the control database. Guarantee: <b>every move happens once, from the state it must be
 * in</b>. Each move is one conditional UPDATE ({@code where status = :from} plus its own condition: the owner, the
 * binding hash), and its row in {@code action_transitions} is written in the same transaction, so two racing moves
 * (an approval and a void, a void and the executor) can't both apply: the second finds the row moved and changes
 * nothing. The idempotency key is a fresh id saved with the proposal, before anything is sent.
 */
@Component
class ActionStore {

    /** An action as stored. {@code paramsJson} is what the card shows; {@code params} is what will be sent. */
    record Row(String actionId, String userId, String taskId, String callId, ActionKind kind, ActionStatus status,
               Map<String, String> params, String paramsJson, String bindingHash, String summary,
               List<String> warnings, String idempotencyKey, int attempts, Instant firstSentAt, String resultJson) {

        ActionView view() {
            return new ActionView(actionId, taskId, callId, kind, status, summary, paramsJson, warnings, bindingHash,
                    resultJson);
        }
    }

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final JsonMapper json;

    ActionStore(JdbcClient jdbc, TransactionTemplate tx, JsonMapper json) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.json = json;
    }

    /**
     * The agent's proposal: AWAITING_APPROVAL, or APPROVED if the policy needs no one's approval. Once per tool call:
     * a retried proposal (same user, task and call id) returns the first one (unique index {@code actions_one_per_call}).
     */
    Row insert(String userId, ActionProposal proposal, Map<String, String> params, ApprovalPolicy.Review review) {
        String actionId = "act-" + UUID.randomUUID();
        ActionStatus status = review.needsApproval() ? AWAITING_APPROVAL : APPROVED;
        return tx.execute(s -> {
            int inserted = jdbc.sql("""
                            insert into actions (action_id, user_id, task_id, call_id, kind, params, binding_hash, summary,
                                                 warnings, status, approved_by, idempotency_key)
                            values (:id, :user, :task, :call, :kind, cast(:params as jsonb), :hash, :summary,
                                    cast(:warnings as jsonb), :status, :approvedBy, :key)
                            on conflict (user_id, task_id, call_id) where call_id is not null do nothing""")
                    .param("id", actionId).param("user", userId).param("task", proposal.taskId())
                    .param("call", proposal.callId()).param("kind", proposal.kind().name())
                    .param("params", json.writeValueAsString(params))
                    .param("hash", BindingHash.of(proposal.kind(), params)).param("summary", review.summary())
                    .param("warnings", json.writeValueAsString(review.warnings())).param("status", status.name())
                    .param("approvedBy", review.needsApproval() ? null : "policy")
                    .param("key", UUID.randomUUID().toString())
                    .update();
            if (inserted == 0) {
                return jdbc.sql("select * from actions where user_id = :u and task_id = :t and call_id = :c")
                        .param("u", userId).param("t", proposal.taskId()).param("c", proposal.callId())
                        .query(this::row).single();
            }
            transition(actionId, null, status, review.needsApproval() ? "agent" : "policy",
                    review.needsApproval() ? "proposed" : "proposed; approved by policy");
            return find(actionId).orElseThrow();
        });
    }

    Optional<Row> find(String actionId) {
        return jdbc.sql("select * from actions where action_id = :id").param("id", actionId).query(this::row)
                .optional();
    }

    /** The user's action; someone else's looks exactly like one that doesn't exist. */
    Row own(String userId, String actionId) {
        return jdbc.sql("select * from actions where action_id = :id and user_id = :user")
                .param("id", actionId).param("user", userId).query(this::row).optional()
                .orElseThrow(() -> new NoSuchElementException("no action " + actionId));
    }

    List<Row> ofTask(String userId, String taskId) {
        return jdbc.sql("select * from actions where user_id = :user and task_id = :task order by created_at")
                .param("user", userId).param("task", taskId).query(this::row).list();
    }

    /** The cards a client shows: waiting for a decision, or for the user to say whether it happened. */
    List<Row> open(String userId) {
        return jdbc.sql("""
                        select * from actions where user_id = :user and status in ('AWAITING_APPROVAL', 'UNKNOWN')
                        order by created_at""")
                .param("user", userId).query(this::row).list();
    }

    /** Whether this user has sent an email to {@code address} through the broker before. */
    boolean hasWrittenTo(String userId, String address) {
        return jdbc.sql("""
                        select exists (select 1 from actions where user_id = :user and kind = 'SEND_EMAIL'
                                       and status = 'DONE' and params ->> 'to' = :to)""")
                .param("user", userId).param("to", address).query(Boolean.class).single();
    }

    // ── Moves: one conditional UPDATE each ──────────────────────────────────────────────────────────────────────

    /** The user's decision, only on the card they saw: still awaiting, theirs, and with the same binding hash. */
    boolean decide(String userId, String actionId, boolean approve, String bindingHash) {
        return move(actionId, AWAITING_APPROVAL, approve ? APPROVED : REJECTED, "user", null,
                approve ? ", approved_by = 'user'" : "", " and user_id = :user and binding_hash = :hash",
                Map.of("user", userId, "hash", bindingHash));
    }

    /**
     * Voids the action if it hasn't started: from AWAITING_APPROVAL, else from APPROVED. Tried in that (forward)
     * order, an approval landing in between is caught by the second try; an action already EXECUTING is left alone,
     * and so is one sent before (approved again after UNKNOWN): the task's follow-up drives it, it isn't silently
     * voided.
     */
    boolean voidIfPending(String userId, String actionId, String reason) {
        var owner = Map.of("user", userId);
        return move(actionId, AWAITING_APPROVAL, VOIDED, "harness", reason, "", " and user_id = :user", owner)
                || move(actionId, APPROVED, VOIDED, "harness", reason, "",
                        " and user_id = :user and first_sent_at is null", owner); // sent before: follow it up instead
    }

    /** The executor starts: only if still APPROVED and the parameters still hash to what was approved. */
    boolean claim(String actionId, String recomputedHash, Instant now) {
        return move(actionId, APPROVED, EXECUTING, "executor", "attempt",
                ", attempts = attempts + 1, attempt_started_at = :now, first_sent_at = coalesce(first_sent_at, :now)",
                " and binding_hash = :hash", Map.of("hash", recomputedHash, "now", Timestamp.from(now)));
    }

    /**
     * A retry claims the recovery of an EXECUTING action: the attempt token. Only if no other attempt has moved it
     * since this one read it ({@code attempts = :seen}), and the earlier attempt is over: it ended with a lost response
     * ({@link #endAttempt}), or it started before {@code staleBefore} (no provider call outlives that). Two retries
     * racing, or a retry racing a slow first attempt, can't both send.
     */
    boolean claimRecovery(String actionId, int seenAttempts, Instant now, Instant staleBefore) {
        return move(actionId, EXECUTING, EXECUTING, "executor", "recovery",
                ", attempts = attempts + 1, attempt_started_at = :now",
                " and attempts = :seen and (attempt_started_at is null or attempt_started_at < :stale)",
                Map.of("now", Timestamp.from(now), "seen", seenAttempts, "stale", Timestamp.from(staleBefore)));
    }

    /** The attempt is over without an answer (its response was lost): a retry may recover it at once. */
    void endAttempt(String actionId, int attempts) {
        jdbc.sql("""
                        update actions set attempt_started_at = null
                        where action_id = :id and status = 'EXECUTING' and attempts = :n""")
                .param("id", actionId).param("n", attempts).update();
    }

    /** The executor settles: DONE, FAILED or UNKNOWN, with what happened. */
    boolean settle(String actionId, ActionStatus to, Map<String, String> result, String note) {
        return move(actionId, EXECUTING, to, "executor", note, ", result = cast(:result as jsonb)", "",
                Map.of("result", json.writeValueAsString(result)));
    }

    /** The user settles an UNKNOWN: it happened (DONE), or it didn't (APPROVED: the executor tries again). */
    boolean resolve(String userId, String actionId, boolean happened) {
        return happened
                ? move(actionId, UNKNOWN, DONE, "user", "the user says it happened", "", " and user_id = :user",
                        Map.of("user", userId))
                : move(actionId, UNKNOWN, APPROVED, "user", "the user says it didn't happen: try again", "",
                        " and user_id = :user", Map.of("user", userId));
    }

    private boolean move(String actionId, ActionStatus from, ActionStatus to, String actor, String note, String set,
                         String where, Map<String, ?> params) {
        return Boolean.TRUE.equals(tx.execute(s -> {
            int moved = jdbc.sql("update actions set status = :to, updated_at = now()" + set
                            + " where action_id = :id and status = :from" + where)
                    .params(params).param("id", actionId).param("from", from.name()).param("to", to.name())
                    .update();
            if (moved == 1) {
                transition(actionId, from, to, actor, note);
            }
            return moved == 1;
        }));
    }

    private void transition(String actionId, ActionStatus from, ActionStatus to, String actor, String note) {
        jdbc.sql("""
                        insert into action_transitions (action_id, from_status, to_status, actor, note)
                        values (:id, :from, :to, :actor, :note)""")
                .param("id", actionId).param("from", from == null ? null : from.name()).param("to", to.name())
                .param("actor", actor).param("note", note).update();
    }

    private Row row(ResultSet rs, int n) throws SQLException {
        String params = rs.getString("params");
        Timestamp firstSent = rs.getTimestamp("first_sent_at");
        return new Row(rs.getString("action_id"), rs.getString("user_id"), rs.getString("task_id"),
                rs.getString("call_id"), ActionKind.valueOf(rs.getString("kind")),
                ActionStatus.valueOf(rs.getString("status")),
                json.readValue(params, new TypeReference<Map<String, String>>() { }), params,
                rs.getString("binding_hash"), rs.getString("summary"),
                json.readValue(rs.getString("warnings"), new TypeReference<List<String>>() { }),
                rs.getString("idempotency_key"), rs.getInt("attempts"), firstSent == null ? null : firstSent.toInstant(),
                rs.getString("result"));
    }
}
