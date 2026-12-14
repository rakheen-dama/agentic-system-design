package com.agenticsystemdesign.incidentinvestigationagent.verify;

import com.agenticsystemdesign.incidentinvestigationagent.evidence.Evidence;
import com.agenticsystemdesign.incidentinvestigationagent.evidence.EvidenceDraft;
import com.agenticsystemdesign.incidentinvestigationagent.evidence.EvidenceStore;
import com.agenticsystemdesign.incidentinvestigationagent.evidence.UnknownEvidenceException;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.Message;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ToolCall;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.AgentStep;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.CallArgs;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.InvestigationRecords;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.InvestigationRecords.Proposal;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.StepDecision;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.StepRequest;
import com.agenticsystemdesign.incidentinvestigationagent.sources.Change;
import com.agenticsystemdesign.incidentinvestigationagent.sources.SourceUnavailableException;
import com.agenticsystemdesign.incidentinvestigationagent.sources.Sources;
import com.agenticsystemdesign.incidentinvestigationagent.sources.SourcesFactory;
import com.agenticsystemdesign.incidentinvestigationagent.trace.TraceLog;
import com.agenticsystemdesign.incidentinvestigationagent.verify.TimelineCheck.Onset;
import com.agenticsystemdesign.incidentinvestigationagent.world.Realm;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import tools.jackson.databind.json.JsonMapper;
import java.util.LinkedHashMap;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** The verifier's activities: the timeline check against the sources, the verifier's model steps, the verdicts. */
@Component
public class VerifyActivitiesImpl implements VerifyActivities {

    /** The symptom when the alert names no metric: the alerting service's error ratio. */
    static final String DEFAULT_SYMPTOM = "http_error_ratio";
    static final Duration ONSET_WINDOW = Duration.ofMinutes(90);
    private static final int EVIDENCE_CHARS = 1_500;

    /** @param metric the series the alert fired on, where the symptom's onset is measured */
    private record Context(String service, String metric, Realm realm, Instant alertAt) { }

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final InvestigationRecords records;
    private final AgentStep agentStep;
    private final EvidenceStore evidence;
    private final SourcesFactory sources;
    private final TraceLog trace;
    private final JsonMapper json;

    VerifyActivitiesImpl(JdbcClient jdbc, TransactionTemplate tx, InvestigationRecords records, AgentStep agentStep,
                         EvidenceStore evidence, SourcesFactory sources, TraceLog trace, JsonMapper json) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.records = records;
        this.agentStep = agentStep;
        this.evidence = evidence;
        this.sources = sources;
        this.trace = trace;
        this.json = json;
    }

    @Override
    public Verdict timeline(String inv, int proposalSeq) {
        Optional<Verdict> earlier = saved(inv, proposalSeq, "TIMELINE");
        if (earlier.isPresent()) {
            return earlier.get();
        }
        Proposal p = records.proposal(inv, proposalSeq).orElseThrow();
        if (p.changeId() == null) {
            return null; // no change named: nothing for the timeline to check
        }
        Context c = context(inv);
        Sources src = sources.forRealm(c.realm());
        Change change;
        Onset onset;
        try {
            change = src.changes(null, c.alertAt().minus(Duration.ofDays(7)), c.alertAt().plus(Duration.ofHours(1)))
                    .stream().filter(ch -> ch.changeId().equalsIgnoreCase(p.changeId())).findFirst().orElse(null);
            onset = TimelineCheck.onset(src.metrics(c.service(), c.metric(), c.alertAt().minus(ONSET_WINDOW),
                    c.alertAt())).orElse(null);
        } catch (SourceUnavailableException e) {
            return null; // a source is down: the timeline can't tell, the verifier still can
        }
        var result = TimelineCheck.check(p.changeId(), change == null ? null : change.ts(), onset);
        Evidence measured = evidence.append(new EvidenceDraft(inv, "harness", "timeline_check", "metrics",
                json.writeValueAsString(query(c, p.changeId())),
                c.alertAt().minus(ONSET_WINDOW), c.alertAt(), headline(c, p.changeId(), change, onset),
                headline(c, p.changeId(), change, onset) + (onset == null ? ""
                        : " (baseline %.4f, threshold %.4f, %d samples in a row)".formatted(onset.baseline(),
                        onset.threshold(), TimelineCheck.SUSTAINED)),
                null, false, false, "harness/timeline/p" + proposalSeq));
        if (!result.decided()) {
            return null;
        }
        return save(new Verdict(inv, proposalSeq, VerdictKind.CONTRADICTED, "TIMELINE", result.reason(),
                List.of(measured.seq())));
    }

    @Override
    public String openVerifier(String inv, int proposalSeq) {
        String author = "verifier-p" + proposalSeq;
        Proposal p = records.proposal(inv, proposalSeq).orElseThrow();
        String cited = p.evidence().stream().map(seq -> evidence.get(inv, seq).map(e -> "\"%s\" (%s): %s"
                        .formatted(e.ref(), e.headline(), cap(e.body()))).orElse(Evidence.ref(seq)))
                .collect(Collectors.joining("\n\n"));
        records.appendOnce(inv, author, author + "/opening", List.of(InvestigationRecords.draft(Message.Kind.USER, """
                Proposed cause (alert at T = %s; tool times are minutes relative to T):
                kind %s, service %s, change %s
                %s
                Still unresolved, by the investigator's account: %s

                Evidence it cites:
                %s""".formatted(context(inv).alertAt(), p.causeKind(), p.service(),
                p.changeId() == null ? "(none)" : p.changeId(), p.statement(),
                p.unresolved().isEmpty() ? "(nothing)" : String.join("; ", p.unresolved()),
                cited.isEmpty() ? "(none)" : cited))));
        return author;
    }

    @Override
    public StepDecision verifierStep(StepRequest request) {
        return agentStep.run(request);
    }

    @Override
    public Judged giveVerdict(String inv, int proposalSeq, ToolCall call) {
        try {
            var args = CallArgs.of(call);
            List<Integer> cited = args.evidence();
            try {
                evidence.requireOwned(inv, cited);
            } catch (UnknownEvidenceException e) {
                throw new CallArgs.Invalid("this investigation has no evidence "
                        + e.missing().stream().map(Evidence::ref).toList());
            }
            Verdict v = save(new Verdict(inv, proposalSeq, args.oneOf("verdict", VerdictKind.class), "MODEL",
                    args.required("reason"), cited));
            return new Judged(CallArgs.ok(call, "Verdict saved: " + v.verdict()), v);
        } catch (CallArgs.Invalid e) {
            return new Judged(CallArgs.invalid(call, e.getMessage()), null);
        }
    }

    @Override
    public Verdict noVerdict(String inv, int proposalSeq, String reason) {
        return save(new Verdict(inv, proposalSeq, VerdictKind.UNRESOLVED, "MODEL", reason, List.of()));
    }

    /** Saves a verdict and its citations once (a retry finds the row); returns what is saved. */
    private Verdict save(Verdict v) {
        tx.executeWithoutResult(status -> {
            int inserted = jdbc.sql("""
                            insert into verdicts (investigation_id, proposal_seq, verdict, checked_by, reason)
                            values (:i, :p, :v, :by, :r) on conflict do nothing""")
                    .param("i", v.investigationId()).param("p", v.proposalSeq()).param("v", v.verdict().name())
                    .param("by", v.checkedBy()).param("r", v.reason()).update();
            if (inserted == 1) {
                for (int ev : v.evidenceSeqs()) {
                    jdbc.sql("""
                                    insert into verdict_evidence (investigation_id, proposal_seq, verdict, evidence_seq)
                                    values (:i, :p, :v, :e)""")
                            .param("i", v.investigationId()).param("p", v.proposalSeq())
                            .param("v", v.verdict().name()).param("e", ev).update();
                }
            }
        });
        trace.record(v.investigationId(), "verdict", Map.of("proposal", v.proposalSeq(), "verdict", v.verdict(),
                "checkedBy", v.checkedBy()));
        return saved(v.investigationId(), v.proposalSeq(), v.checkedBy()).orElseThrow();
    }

    private Optional<Verdict> saved(String inv, int proposalSeq, String checkedBy) {
        return jdbc.sql("""
                        select v.verdict, v.reason,
                               coalesce((select array_agg(e.evidence_seq order by e.evidence_seq) from verdict_evidence e
                                         where e.investigation_id = v.investigation_id
                                           and e.proposal_seq = v.proposal_seq and e.verdict = v.verdict), '{}')
                        from verdicts v where v.investigation_id = :i and v.proposal_seq = :p and v.checked_by = :by
                        order by v.created_at limit 1""")
                .param("i", inv).param("p", proposalSeq).param("by", checkedBy)
                .query((rs, n) -> new Verdict(inv, proposalSeq, VerdictKind.valueOf(rs.getString(1)), checkedBy,
                        rs.getString(2), List.of((Integer[]) rs.getArray(3).getArray())))
                .optional();
    }

    private Context context(String inv) {
        return jdbc.sql("""
                        select i.service, coalesce(a.metric, :symptom), i.realm, i.as_of, a.triggered_at
                        from investigations i join alerts a on a.alert_id = i.primary_alert_id where i.id = :i""")
                .param("i", inv).param("symptom", DEFAULT_SYMPTOM)
                .query((rs, n) -> new Context(rs.getString(1), rs.getString(2), new Realm(rs.getString(3),
                        rs.getTimestamp(4) == null ? null : rs.getTimestamp(4).toInstant()),
                        rs.getTimestamp(5).toInstant()))
                .single();
    }

    /** The query as JSON built by the mapper: a model-supplied change id can't change its structure. */
    private static Map<String, String> query(Context c, String changeId) {
        Map<String, String> q = new LinkedHashMap<>();
        q.put("service", c.service());
        q.put("metric", c.metric());
        q.put("change_id", changeId);
        return q;
    }

    private static String headline(Context c, String changeId, Change change, Onset onset) {
        String symptom = onset == null
                ? "%s %s: no sustained departure from baseline found".formatted(c.service(), c.metric())
                : "%s %s left its baseline at T%+d min (%s)".formatted(c.service(), c.metric(),
                Duration.between(c.alertAt(), onset.at()).toMinutes(), onset.at());
        String when = change == null ? changeId + " is not in the change history"
                : "%s went out at T%+d min (%s)".formatted(changeId, Duration.between(c.alertAt(), change.ts())
                .toMinutes(), change.ts());
        return symptom + "; " + when;
    }

    private static String cap(String body) {
        return body.length() <= EVIDENCE_CHARS ? body : body.substring(0, EVIDENCE_CHARS) + " [...]";
    }
}
