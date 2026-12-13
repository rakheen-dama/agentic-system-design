package com.agenticsystemdesign.evals.online;

import com.agenticsystemdesign.evals.agent.AgentResult;
import com.agenticsystemdesign.evals.agent.SystemVersion;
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
 * against a version that didn't serve it.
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

    /** The conversation and its online checks, in one transaction. */
    void save(Conversation c, SystemVersion version, AgentResult result, List<CheckResult> checks) {
        tx.executeWithoutResult(status -> {
            jdbc.sql("""
                            insert into conversations (conversation_id, customer_id, experiment_id, arm, version_id,
                                                       version, message, reply, outcome, order_id, trace,
                                                       world_snapshot, as_of, latency_ms, cost_usd, resolved)
                            values (?, ?, ?, ?, ?, cast(? as jsonb), ?, ?, ?, ?, cast(? as jsonb), cast(? as jsonb),
                                    ?, ?, ?, ?)""")
                    .params(c.conversationId(), c.customerId(), c.experimentId(), c.arm(), c.versionId(),
                            json.writeValueAsString(version), c.message(), c.reply(), c.outcome().name(),
                            c.orderId(), json.writeValueAsString(c.trace()), json.writeValueAsString(c.snapshot()),
                            c.snapshot().asOf(), result.latencyMs(), result.costUsd(),
                            result.outcome() == AgentResult.Outcome.REPLIED)
                    .update();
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

    public Optional<Conversation> find(String conversationId) {
        return jdbc.sql("""
                        select conversation_id, customer_id, experiment_id, arm, version_id, message, reply, outcome,
                               order_id, trace::text as trace, world_snapshot::text as world_snapshot
                        from conversations where conversation_id = ?""")
                .param(conversationId)
                .query((rs, n) -> new Conversation(rs.getString("conversation_id"), rs.getString("customer_id"),
                        rs.getString("experiment_id"), rs.getString("arm"), rs.getString("version_id"),
                        rs.getString("message"), rs.getString("reply"),
                        AgentResult.Outcome.valueOf(rs.getString("outcome")), rs.getString("order_id"),
                        json.readValue(rs.getString("trace"), TRACE),
                        json.readValue(rs.getString("world_snapshot"), WorldSnapshot.class)))
                .optional();
    }

    public boolean exists(String conversationId) {
        return jdbc.sql("select count(*) from conversations where conversation_id = ?").param(conversationId)
                .query(Integer.class).single() > 0;
    }
}
