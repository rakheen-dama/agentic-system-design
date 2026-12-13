package com.agenticsystemdesign.evals.online;

import com.agenticsystemdesign.evals.agent.AgentResult;
import com.agenticsystemdesign.evals.agent.TraceEvent;
import com.agenticsystemdesign.evals.grade.CheckResult;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * The production record (plumbing): conversations with their online checks, and the shadow runs beside them.
 * Every signal is keyed by the conversation, and the conversation names its version, so nothing is counted
 * against a version that didn't serve it. A conversation is written IN_PROGRESS before its agent runs and
 * completed to DONE after; everything that reads conversations reads DONE ones.
 */
@Component
public class Conversations {

    private static final TypeReference<List<TraceEvent>> TRACE = new TypeReference<>() { };

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final TransactionOperations tx;

    public Conversations(JdbcClient jdbc, JsonMapper json, TransactionOperations tx) {
        this.jdbc = jdbc;
        this.json = json;
        this.tx = tx;
    }

    /**
     * Before the agent runs: the conversation exists, IN_PROGRESS, with the version that will serve it and the world
     * it will see. Committed on its own, so any refund the agent makes can name it (refunds has a foreign key).
     */
    void begin(String conversationId, String customerId, VersionRouter.Route route, String message,
               WorldSnapshot snapshot) {
        jdbc.sql("""
                        insert into conversations (conversation_id, status, customer_id, experiment_id, arm, version_id,
                                                   version, message, world_snapshot, as_of)
                        values (?, 'IN_PROGRESS', ?, ?, ?, ?, cast(? as jsonb), ?, cast(? as jsonb), ?)""")
                .params(conversationId, customerId, route.experimentId(),
                        route.arm() == null ? null : route.arm().name(), route.version().id(),
                        json.writeValueAsString(route.version()), message, json.writeValueAsString(snapshot),
                        snapshot.asOf())
                .update();
    }

    /** After the agent: what it did, DONE, and its online checks, in one transaction. */
    void complete(Conversation c, AgentResult result, List<CheckResult> checks) {
        tx.executeWithoutResult(status -> {
            int updated = jdbc.sql("""
                            update conversations
                            set status = 'DONE', reply = ?, outcome = ?, order_id = ?, trace = cast(? as jsonb),
                                latency_ms = ?, cost_usd = ?, resolved = ?
                            where conversation_id = ? and status = 'IN_PROGRESS'""")
                    .params(c.reply(), c.outcome().name(), c.orderId(), json.writeValueAsString(c.trace()),
                            result.latencyMs(), result.costUsd(), result.outcome() == AgentResult.Outcome.REPLIED,
                            c.conversationId())
                    .update();
            if (updated != 1) {
                throw new IllegalStateException("conversation " + c.conversationId() + " is not in progress");
            }
            for (CheckResult check : checks) {
                jdbc.sql("""
                                insert into online_checks (conversation_id, check_name, grader_version, verdict,
                                                           explanation)
                                values (?, ?, ?, ?, ?)""")
                        .params(c.conversationId(), check.check(), check.graderVersion(), check.verdict().name(),
                                check.explanation())
                        .update();
            }
        });
    }

    void saveShadow(String conversationId, String versionId, AgentResult result, String wouldRefundJson,
                    Divergence divergence) {
        jdbc.sql("""
                        insert into shadow_runs (conversation_id, version_id, reply, outcome, trace, would_refund,
                                                 diverged, divergence)
                        values (?, ?, ?, ?, cast(? as jsonb), cast(? as jsonb), ?, ?)
                        on conflict do nothing""")
                .params(conversationId, versionId, result.reply(), result.outcome().name(),
                        json.writeValueAsString(result.trace()), wouldRefundJson, divergence.diverged(),
                        divergence.description())
                .update();
    }

    /** A DONE conversation (one still in progress has no reply or trace to read). */
    public Optional<Conversation> find(String conversationId) {
        return jdbc.sql("""
                        select conversation_id, customer_id, experiment_id, arm, version_id, message, reply, outcome,
                               order_id, trace::text as trace, world_snapshot::text as world_snapshot
                        from conversations where conversation_id = ? and status = 'DONE'""")
                .param(conversationId)
                .query((rs, n) -> new Conversation(rs.getString("conversation_id"), rs.getString("customer_id"),
                        rs.getString("experiment_id"), rs.getString("arm"), rs.getString("version_id"),
                        rs.getString("message"), rs.getString("reply"),
                        AgentResult.Outcome.valueOf(rs.getString("outcome")), rs.getString("order_id"),
                        json.readValue(rs.getString("trace"), TRACE),
                        json.readValue(rs.getString("world_snapshot"), WorldSnapshot.class)))
                .optional();
    }

    /** Whether the conversation exists and is DONE: one still in progress has nothing to give feedback on yet. */
    public boolean exists(String conversationId) {
        return jdbc.sql("select count(*) from conversations where conversation_id = ? and status = 'DONE'")
                .param(conversationId).query(Integer.class).single() > 0;
    }
}
