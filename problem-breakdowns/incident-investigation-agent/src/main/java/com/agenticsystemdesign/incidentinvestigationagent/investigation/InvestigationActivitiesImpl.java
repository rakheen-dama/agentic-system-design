package com.agenticsystemdesign.incidentinvestigationagent.investigation;

import com.agenticsystemdesign.incidentinvestigationagent.AgentProperties;
import com.agenticsystemdesign.incidentinvestigationagent.catalog.HeadStart;
import com.agenticsystemdesign.incidentinvestigationagent.evidence.Evidence;
import com.agenticsystemdesign.incidentinvestigationagent.evidence.EvidenceStore;
import com.agenticsystemdesign.incidentinvestigationagent.evidence.UnknownEvidenceException;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.BudgetLedger;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.Message;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ToolCall;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.InvestigationRecords.Proposal;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.Delegation;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.LeadAssignment;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.LeadReport;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.LeadResult;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.Preparation;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.ProposalDraft;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.Recorded;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.RunLimits;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.StepDecision;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.StepRequest;
import com.agenticsystemdesign.incidentinvestigationagent.notify.ReportInput;
import com.agenticsystemdesign.incidentinvestigationagent.notify.ReportLabel;
import com.agenticsystemdesign.incidentinvestigationagent.temporal.Heartbeats;
import com.agenticsystemdesign.incidentinvestigationagent.tools.AuthorKind;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolContext;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolOutcome;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolRunner;
import com.agenticsystemdesign.incidentinvestigationagent.trace.TraceLog;
import com.agenticsystemdesign.incidentinvestigationagent.world.Realm;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The investigation's activities: the records behind the workflows, the model step and the gated tools. */
@Component
public class InvestigationActivitiesImpl implements InvestigationActivities {

    static final String HARNESS = "harness";

    private final JdbcClient jdbc;
    private final InvestigationRecords records;
    private final AgentStep agentStep;
    private final BudgetLedger budgets;
    private final ToolRunner tools;
    private final HeadStart headStart;
    private final EvidenceStore evidence;
    private final TraceLog trace;
    private final AgentProperties properties;

    InvestigationActivitiesImpl(JdbcClient jdbc, InvestigationRecords records, AgentStep agentStep,
                                BudgetLedger budgets, ToolRunner tools, HeadStart headStart, EvidenceStore evidence,
                                TraceLog trace, AgentProperties properties) {
        this.jdbc = jdbc;
        this.records = records;
        this.agentStep = agentStep;
        this.budgets = budgets;
        this.tools = tools;
        this.headStart = headStart;
        this.evidence = evidence;
        this.trace = trace;
        this.properties = properties;
    }

    @Override
    public Preparation prepare(String investigationId) {
        jdbc.sql("""
                        update investigations set status = 'INVESTIGATING', started_at = coalesce(started_at, now())
                        where id = :i and status = 'QUEUED'""")
                .param("i", investigationId).update();
        var l = properties.limits();
        var n = properties.notifications();
        var limits = new RunLimits(l.softTime().toMillis(), l.hardTime().toMillis(), l.softBudgetFraction(),
                l.maxLeadSteps(), l.maxSubSteps(), l.repairLimit(), l.maxLeadsPerRound(), l.maxRounds(),
                l.maxVerifyRounds(), n.updateInterval().toMillis(), n.heartbeat().toMillis());
        return jdbc.sql("""
                        select i.id, i.service, i.realm, i.as_of, a.triggered_at, i.version, i.slack_channel
                        from investigations i join alerts a on a.alert_id = i.primary_alert_id where i.id = :i""")
                .param("i", investigationId)
                .query((rs, row) -> {
                    Timestamp asOf = rs.getTimestamp(4);
                    String version = rs.getString(6);
                    return new Preparation(rs.getString(1), rs.getString(2), rs.getString(3),
                            asOf == null ? null : asOf.toInstant(), rs.getTimestamp(5).toInstant(), version,
                            InvestigationVersion.parse(version).verifier(), rs.getString(7), limits);
                })
                .single();
    }

    @Override
    public void headStart(String investigationId) {
        if (!records.turns(investigationId, "lead").isEmpty()) {
            return; // done before this attempt: the head start's lookups are saved evidence, not repeated
        }
        Preparation p = prepare(investigationId);
        String summary = jdbc.sql("""
                        select a.summary from investigations i join alerts a on a.alert_id = i.primary_alert_id
                        where i.id = :i""").param("i", investigationId).query(String.class).single();
        var ctx = new ToolContext(investigationId, HARNESS, AuthorKind.LEAD, new Realm(p.realm(), p.asOf()),
                p.alertAt());
        String block = headStart.build(ctx, p.service(), summary);
        records.appendOnce(investigationId, "lead", "lead/opening", List.of(InvestigationRecords.draft(
                Message.Kind.USER, """
                        Alert on %s at T = %s: %s
                        Tool times are minutes relative to T (negative = before the alert).

                        %s""".formatted(p.service(), p.alertAt(), summary, block))));
    }

    @Override
    public void openLead(LeadAssignment a) {
        Map<Integer, String> headlines = records.headlines(a.investigationId());
        String passed = a.evidenceSeqs().isEmpty() ? "(none)" : a.evidenceSeqs().stream()
                .map(s -> "- \"" + Evidence.ref(s) + "\": " + headlines.getOrDefault(s, "?"))
                .collect(Collectors.joining("\n"));
        records.appendOnce(a.investigationId(), a.author(), a.author() + "/opening", List.of(
                InvestigationRecords.draft(Message.Kind.USER, """
                        Your lead: %s
                        Service: %s
                        The alert fired at T = %s. Tool times are minutes relative to T (negative = before).
                        Evidence the lead investigator passed (get_evidence shows any of it in full):
                        %s""".formatted(a.question(), a.service(), a.alertAt(), passed))));
    }

    @Override
    public StepDecision step(StepRequest request) {
        return agentStep.run(request);
    }

    @Override
    public ToolOutcome runTool(ToolContext ctx, ToolCall call) {
        return Heartbeats.beating(() -> tools.run(ctx, call));
    }

    @Override
    public void appendResults(String investigationId, String author, int step, List<ToolOutcome> outcomes) {
        records.appendOnce(investigationId, author, author + "/step-" + step + "/results", outcomes.stream()
                .map(o -> new Turn(0, Message.Kind.TOOL, null, o.content(), null, o.callId(), o.tool(),
                        o.evidenceSeqs(), null))
                .toList());
    }

    @Override
    public ToolOutcome recordFinding(String investigationId, String author, ToolCall call) {
        try {
            var args = CallArgs.of(call);
            String kind = args.oneOf("kind", FindingKind.class).name();
            String statement = args.required("statement");
            List<Integer> cited = owned(investigationId, args.evidence());
            if (kind.equals("OBSERVED") && cited.isEmpty()) {
                throw new CallArgs.Invalid("an OBSERVED finding must cite the evidence that shows it");
            }
            int seq = records.insertFinding(investigationId, author, kind, statement, cited);
            return CallArgs.ok(call, "Recorded finding " + seq + " (" + kind + ").");
        } catch (CallArgs.Invalid e) {
            return CallArgs.invalid(call, e.getMessage());
        }
    }

    enum FindingKind { OBSERVED, SUSPECTED, RULED_OUT }

    enum LeadStatus { ESTABLISHED, RULED_OUT, UNRESOLVED }

    @Override
    public Delegation assignLeads(Preparation p, int round, int firstLeadNo, ToolCall call) {
        try {
            var items = CallArgs.of(call).objects("leads");
            int max = p.limits().maxLeadsPerRound();
            if (items.isEmpty() || items.size() > max) {
                throw new CallArgs.Invalid("give between 1 and " + max + " leads");
            }
            List<LeadAssignment> leads = new ArrayList<>();
            for (CallArgs lead : items) {
                leads.add(new LeadAssignment(p.investigationId(), round, firstLeadNo + leads.size(),
                        lead.required("question"), lead.required("service"),
                        owned(p.investigationId(), lead.evidence()), p.realm(), p.asOf(), p.alertAt(), p.limits()));
            }
            leads.forEach(records::assignLead);
            trace.record(p.investigationId(), "leads_delegated", Map.of("round", round, "leads", leads.size()));
            return new Delegation(leads, null);
        } catch (CallArgs.Invalid e) {
            return new Delegation(List.of(), CallArgs.invalid(call, e.getMessage()));
        }
    }

    @Override
    public LeadReport reportLead(LeadAssignment a, ToolCall call) {
        try {
            var args = CallArgs.of(call);
            var result = new LeadResult(a.leadNo(), args.oneOf("status", LeadStatus.class).name(),
                    args.required("statement"), owned(a.investigationId(), args.evidence()));
            records.closeLead(a.investigationId(), result);
            return new LeadReport(CallArgs.ok(call, "Reported to the lead investigator."), result);
        } catch (CallArgs.Invalid e) {
            return new LeadReport(CallArgs.invalid(call, e.getMessage()), null);
        }
    }

    @Override
    public void closeLead(LeadAssignment a, String statement) {
        records.closeLead(a.investigationId(), new LeadResult(a.leadNo(), "UNRESOLVED", statement, List.of()));
    }

    @Override
    public Recorded conclude(String investigationId, String author, ToolCall call) {
        try {
            var args = CallArgs.of(call);
            var draft = new ProposalDraft(investigationId, author, args.oneOf("cause_kind", CauseKind.class),
                    args.required("service"), args.changeId("change_id"), args.required("statement"),
                    owned(investigationId, args.evidence()), args.strings("unresolved"));
            int seq = records.insertProposal(draft);
            return new Recorded(CallArgs.ok(call, "Proposal " + seq + " saved."), seq);
        } catch (CallArgs.Invalid e) {
            return new Recorded(CallArgs.invalid(call, e.getMessage()), 0);
        }
    }

    @Override
    public ReportInput report(String investigationId, ReportLabel label, Integer proposalSeq, String verdict,
                              String why) {
        List<String> parts = new ArrayList<>();
        Proposal p = proposalSeq == null ? null : records.proposal(investigationId, proposalSeq).orElseThrow();
        if (p != null) {
            parts.add("%s: %s on %s%s. %s".formatted(label, p.causeKind(), p.service(),
                    p.changeId() == null ? "" : " (" + p.changeId() + ")", p.statement()));
            if (!p.evidence().isEmpty()) {
                parts.add("Evidence: " + p.evidence().stream().map(Evidence::ref).collect(Collectors.joining(", ")));
            }
            if (!p.unresolved().isEmpty()) {
                parts.add("Unresolved: " + String.join("; ", p.unresolved()));
            }
        } else {
            parts.add(label + ": no cause established.");
        }
        if (why != null && !why.isBlank()) {
            parts.add(why);
        }
        parts.add("\nWhat the investigation found:\n" + records.findings(investigationId).summary());
        return new ReportInput(label, proposalSeq, verdict, String.join("\n", parts));
    }

    @Override
    public void setStatus(String investigationId, InvestigationStatus status) {
        jdbc.sql("update investigations set status = :s where id = :i and finished_at is null")
                .param("s", status.name()).param("i", investigationId).update();
    }

    @Override
    public void closeBudget(String investigationId, String reason) {
        budgets.close(investigationId);
        trace.record(investigationId, "hard_limit", Map.of("reason", reason));
    }

    @Override
    public void finish(String investigationId, InvestigationStatus status) {
        jdbc.sql("update investigations set status = :s, finished_at = coalesce(finished_at, now()) where id = :i")
                .param("s", status.name()).param("i", investigationId).update();
    }

    /** The cited seqs, if every one is this investigation's evidence; else a message naming the strangers. */
    private List<Integer> owned(String investigationId, List<Integer> seqs) {
        try {
            evidence.requireOwned(investigationId, seqs);
            return seqs;
        } catch (UnknownEvidenceException e) {
            throw new CallArgs.Invalid("this investigation has no evidence "
                    + e.missing().stream().map(Evidence::ref).toList() + "; cite ids from your tool results");
        }
    }
}
