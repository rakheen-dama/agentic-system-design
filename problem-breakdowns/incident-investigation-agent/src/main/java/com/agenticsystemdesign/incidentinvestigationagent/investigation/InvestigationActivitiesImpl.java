package com.agenticsystemdesign.incidentinvestigationagent.investigation;

import com.agenticsystemdesign.incidentinvestigationagent.AgentProperties;
import com.agenticsystemdesign.incidentinvestigationagent.evidence.EvidenceStore;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.BudgetExceededException;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.BudgetLedger;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ContextOverflowException;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.Message;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ModelException;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ModelGateway;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ModelRequest;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ModelResponse;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ModelUnavailableException;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.Role;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ToolCall;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.Preparation;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.ProposalDraft;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.RunLimits;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.StepDecision;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.StepRequest;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.Stop;
import com.agenticsystemdesign.incidentinvestigationagent.temporal.Heartbeats;
import com.agenticsystemdesign.incidentinvestigationagent.tools.AuthorKind;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolContext;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolOutcome;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolRunner;
import java.sql.Timestamp;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * The investigation's activities. {@code prepare}, {@code runTool}, {@code saveProposal}, {@code closeBudget} and
 * {@code finish} are the real thing; {@code step} is a placeholder (WP0): one call with the alert and no tools.
 * WP-B replaces it with the context assembler, the turn log and compaction.
 */
@Component
public class InvestigationActivitiesImpl implements InvestigationActivities {

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final JsonMapper json;
    private final ModelGateway gateway;
    private final BudgetLedger budgets;
    private final ToolRunner tools;
    private final EvidenceStore evidence;
    private final AgentProperties properties;

    InvestigationActivitiesImpl(JdbcClient jdbc, TransactionTemplate tx, JsonMapper json, ModelGateway gateway,
                                BudgetLedger budgets, ToolRunner tools, EvidenceStore evidence,
                                AgentProperties properties) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.json = json;
        this.gateway = gateway;
        this.budgets = budgets;
        this.tools = tools;
        this.evidence = evidence;
        this.properties = properties;
    }

    @Override
    public Preparation prepare(String investigationId) {
        jdbc.sql("""
                        update investigations set status = 'INVESTIGATING', started_at = coalesce(started_at, now())
                        where id = :i and status = 'QUEUED'""")
                .param("i", investigationId).update();
        var l = properties.limits();
        var limits = new RunLimits(l.softTime().toMillis(), l.hardTime().toMillis(), l.softBudgetFraction(),
                l.maxLeadSteps(), l.maxSubSteps(), l.repairLimit(), l.maxLeadsPerRound(), l.maxRounds(),
                l.maxVerifyRounds());
        return jdbc.sql("""
                        select i.id, i.service, i.realm, i.as_of, a.triggered_at, i.version, i.slack_channel
                        from investigations i join alerts a on a.alert_id = i.primary_alert_id where i.id = :i""")
                .param("i", investigationId)
                .query((rs, n) -> {
                    Timestamp asOf = rs.getTimestamp(4);
                    String version = rs.getString(6);
                    return new Preparation(rs.getString(1), rs.getString(2), rs.getString(3),
                            asOf == null ? null : asOf.toInstant(), rs.getTimestamp(5).toInstant(), version,
                            InvestigationVersion.parse(version).verifier(), rs.getString(7), limits);
                })
                .single();
    }

    @Override
    public StepDecision step(StepRequest request) {
        String alert = jdbc.sql("""
                        select a.summary from investigations i join alerts a on a.alert_id = i.primary_alert_id
                        where i.id = :i""")
                .param("i", request.investigationId()).query(String.class).single();
        var call = ModelRequest.of(request.author() + "/step-" + request.step(),
                List.of(Message.system("You investigate production alerts at Marlow Market."),
                        Message.user("Alert: " + alert)),
                List.of(), properties.context().replyTokens());
        try {
            ModelResponse r = Heartbeats.beating(() -> gateway.call(role(request.authorKind()),
                    request.investigationId(), request.author(), call));
            Stop stop = r.content().isBlank() && r.toolCalls().isEmpty() ? Stop.EMPTY : Stop.OK;
            return new StepDecision(r.content(), r.toolCalls(), stop, null);
        } catch (BudgetExceededException e) {
            return new StepDecision("", List.of(), Stop.BUDGET, e.getMessage());
        } catch (ContextOverflowException e) {
            return new StepDecision("", List.of(), Stop.CONTEXT, e.getMessage());
        } catch (ModelUnavailableException e) {
            return new StepDecision("", List.of(), Stop.MODEL_DOWN, e.getMessage());
        } catch (ModelException e) {
            if (ModelException.isMalformedToolCall(e)) {
                return new StepDecision("", List.of(), Stop.MALFORMED, e.getMessage());
            }
            throw e;
        }
    }

    @Override
    public ToolOutcome runTool(ToolContext ctx, ToolCall call) {
        return Heartbeats.beating(() -> tools.run(ctx, call));
    }

    @Override
    public int saveProposal(ProposalDraft p) {
        evidence.requireOwned(p.investigationId(), p.evidenceSeqs());
        return tx.execute(status -> {
            jdbc.sql("select id from investigations where id = :i for update").param("i", p.investigationId())
                    .query(String.class).single();
            int seq = jdbc.sql("""
                            insert into proposals (investigation_id, seq, author, cause_kind, service, change_id,
                                                   statement, unresolved)
                            select :i, coalesce(max(seq), 0) + 1, :author, :kind, :service, :change, :statement,
                                   cast(:unresolved as jsonb)
                            from proposals where investigation_id = :i
                            returning seq""")
                    .param("i", p.investigationId()).param("author", p.author()).param("kind", p.causeKind().name())
                    .param("service", p.service()).param("change", p.changeId()).param("statement", p.statement())
                    .param("unresolved", json.writeValueAsString(p.unresolved() == null ? List.of() : p.unresolved()))
                    .query(Integer.class).single();
            for (int ev : p.evidenceSeqs().stream().distinct().toList()) {
                jdbc.sql("""
                                insert into proposal_evidence (investigation_id, proposal_seq, evidence_seq)
                                values (:i, :p, :e)""")
                        .param("i", p.investigationId()).param("p", seq).param("e", ev).update();
            }
            return seq;
        });
    }

    @Override
    public void closeBudget(String investigationId) {
        budgets.close(investigationId);
    }

    @Override
    public void finish(String investigationId, InvestigationStatus status) {
        jdbc.sql("update investigations set status = :s, finished_at = coalesce(finished_at, now()) where id = :i")
                .param("s", status.name()).param("i", investigationId).update();
    }

    static Role role(AuthorKind kind) {
        return switch (kind) {
            case LEAD -> Role.LEAD;
            case SUBAGENT -> Role.SUBAGENT;
            case VERIFIER -> Role.VERIFIER;
        };
    }
}
