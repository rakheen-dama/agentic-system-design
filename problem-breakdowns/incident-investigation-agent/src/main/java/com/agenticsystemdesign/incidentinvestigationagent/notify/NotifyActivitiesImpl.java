package com.agenticsystemdesign.incidentinvestigationagent.notify;

import com.agenticsystemdesign.incidentinvestigationagent.AgentProperties;
import com.agenticsystemdesign.incidentinvestigationagent.catalog.Catalog;
import com.agenticsystemdesign.incidentinvestigationagent.catalog.CatalogHeadStart;
import com.agenticsystemdesign.incidentinvestigationagent.catalog.Relationship;
import com.agenticsystemdesign.incidentinvestigationagent.catalog.ServiceInfo;
import com.agenticsystemdesign.incidentinvestigationagent.evidence.Evidence;
import com.agenticsystemdesign.incidentinvestigationagent.evidence.EvidenceStore;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.Findings;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.InvestigationRecords;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.InvestigationRecords.Proposal;
import com.agenticsystemdesign.incidentinvestigationagent.notify.Summarizer.Answer;
import com.agenticsystemdesign.incidentinvestigationagent.notify.UpdatePolicy.Delivery;
import com.agenticsystemdesign.incidentinvestigationagent.notify.UpdatePolicy.Row;
import com.agenticsystemdesign.incidentinvestigationagent.slack.Slack;
import com.agenticsystemdesign.incidentinvestigationagent.slack.SlackMessage;
import com.agenticsystemdesign.incidentinvestigationagent.sources.Change;
import com.agenticsystemdesign.incidentinvestigationagent.sources.SourceUnavailableException;
import com.agenticsystemdesign.incidentinvestigationagent.sources.SourcesFactory;
import com.agenticsystemdesign.incidentinvestigationagent.world.Realm;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Responders' side, beside the investigation: an initial assessment from facts (no model), an update only when the
 * findings changed and the summarizer judges them worth it, a heartbeat without a model call, and the report. Every
 * message is an {@code updates} row first and is posted once ({@link UpdatePolicy}).
 */
@Component
public class NotifyActivitiesImpl implements NotifyActivities {

    private record Alert(String summary, String service, Instant at, String url, Realm realm) {

        String line() {
            return "%s on %s at %s".formatted(summary, service, at);
        }
    }

    private static final Duration CHANGES_BEFORE = Duration.ofHours(2);
    private static final int HISTORY = 100;

    private final UpdateLog updates;
    private final Summarizer summarizer;
    private final Slack slack;
    private final InvestigationRecords records;
    private final EvidenceStore evidence;
    private final Catalog catalog;
    private final SourcesFactory sources;
    private final JdbcClient jdbc;
    private final Duration heartbeat;

    NotifyActivitiesImpl(UpdateLog updates, Summarizer summarizer, Slack slack, InvestigationRecords records,
                         EvidenceStore evidence, Catalog catalog, SourcesFactory sources, JdbcClient jdbc,
                         AgentProperties properties) {
        this.updates = updates;
        this.summarizer = summarizer;
        this.slack = slack;
        this.records = records;
        this.evidence = evidence;
        this.catalog = catalog;
        this.sources = sources;
        this.jdbc = jdbc;
        this.heartbeat = properties.notifications().heartbeat();
    }

    @Override
    public UpdateResult initialAssessment(String inv) {
        Row row = publish(inv, "INITIAL", 0, () -> initialText(inv));
        return new UpdateResult(true, 0, row.seq());
    }

    @Override
    public UpdateResult maybeUpdate(String inv, int lastVersion) {
        Findings findings = records.findings(inv);
        int version = findings.version();
        if (!UpdatePolicy.worthAsking(version, lastVersion)) {
            return new UpdateResult(false, lastVersion, null);
        }
        Row row = publish(inv, "FINDING", version, () -> summarized(inv, version, findings));
        return row == null ? new UpdateResult(false, version, null)
                : new UpdateResult(true, row.findingsVersion(), row.seq());
    }

    @Override
    public UpdateResult heartbeat(String inv) {
        Findings findings = records.findings(inv);
        Row row = publish(inv, "HEARTBEAT", findings.version(), () -> ResponderText.heartbeat(findings.summary()));
        return new UpdateResult(true, row.findingsVersion(), row.seq());
    }

    @Override
    public void finalReport(String inv, ReportInput report) {
        String text = savedReport(inv).orElseGet(() -> saveReport(inv, report));
        publish(inv, "FINAL", records.findings(inv).version(), () -> text);
    }

    // ── Posted once ──────────────────────────────────────────────────────────

    /** The row first (or this request's row from an earlier attempt), then the post; null when there is none. */
    private Row publish(String inv, String kind, int version, Supplier<String> text) {
        Row latest = updates.latest(inv).orElse(null);
        boolean fresh = !UpdatePolicy.resumes(latest, kind, version, Instant.now(), heartbeat);
        Row row = latest;
        if (fresh) {
            String t = text.get();
            if (t == null) {
                return null;
            }
            row = updates.write(inv, kind, version, t, UpdatePolicy.cited(t, records.headlines(inv).keySet()));
        }
        Delivery delivery = UpdatePolicy.delivery(row, fresh);
        if (delivery == Delivery.DONE) {
            return row;
        }
        UpdateLog.Thread thread = updates.thread(inv);
        String updateId = UpdatePolicy.updateId(inv, row.seq());
        Optional<String> earlier = delivery == Delivery.READ_BACK
                ? UpdatePolicy.postedTs(readBack(thread), updateId) : Optional.empty();
        Row posting = row;
        String ts = earlier.orElseGet(() -> slack.post(thread.channel(), thread.threadTs(), posting.text(),
                UpdatePolicy.metadata(updateId)));
        updates.posted(inv, row, ts);
        return row;
    }

    /** The thread, or for its first message (no thread yet) the channel's latest messages. */
    private List<SlackMessage> readBack(UpdateLog.Thread thread) {
        return thread.threadTs() == null ? slack.history(thread.channel(), HISTORY)
                : slack.replies(thread.channel(), thread.threadTs());
    }

    // ── What each message says ───────────────────────────────────────────────

    /** Facts only: the alert, the changes before it on the service and its dependencies, the head start's ids. */
    private String initialText(String inv) {
        Alert alert = alert(inv);
        List<Relationship> dependencies = catalog.dependencies(alert.service());
        Set<String> scope = dependencies.stream().map(Relationship::target).collect(Collectors.toSet());
        scope.add(alert.service());
        List<Change> changes;
        try {
            changes = sources.forRealm(alert.realm()).changes(null, alert.at().minus(CHANGES_BEFORE), alert.at())
                    .stream().filter(c -> scope.contains(c.service()))
                    .sorted(Comparator.comparing(Change::ts).reversed()).toList();
        } catch (SourceUnavailableException e) {
            changes = null;
        }
        List<Evidence> headStart = evidence.list(inv).stream()
                .filter(e -> CatalogHeadStart.AUTHOR.equals(e.author())).toList();
        String name = catalog.service(alert.service()).map(ServiceInfo::displayName).orElse(alert.service());
        return ResponderText.initial(alert.summary(), alert.service(), name, alert.at(), alert.url(), changes,
                dependencies, catalog.dependents(alert.service()), headStart);
    }

    /** The summarizer's post, citing only this investigation's evidence; null when it isn't worth one. */
    private String summarized(String inv, int version, Findings findings) {
        Optional<Answer> answer = summarizer.update(inv, version, alert(inv).line(), findings.summary(),
                updates.lastPosted(inv).orElse("(nothing yet)")).filter(Answer::posts);
        if (answer.isEmpty()) {
            return null;
        }
        List<Evidence> all = evidence.list(inv);
        Set<Integer> owned = all.stream().map(Evidence::seq).collect(Collectors.toSet());
        List<Integer> cited = UpdatePolicy.cited(String.join(" ", answer.get().evidenceIds()), owned);
        return ResponderText.withEvidence(UpdatePolicy.withoutStrangers(answer.get().message(), owned),
                all.stream().filter(e -> cited.contains(e.seq())).toList());
    }

    /**
     * Saves the report row (the label is the workflow's, from the verdict; the database refuses LIKELY without a
     * SUPPORTED verdict) and returns its text. Its prose may be the summarizer's, never on the hard path.
     */
    private String saveReport(String inv, ReportInput r) {
        List<Evidence> all = evidence.list(inv);
        Set<Integer> owned = all.stream().map(Evidence::seq).collect(Collectors.toSet());
        Optional<Proposal> proposal = r.proposalSeq() == null ? Optional.empty()
                : records.proposal(inv, r.proposalSeq());
        List<Integer> cited = new ArrayList<>(proposal.map(Proposal::evidence).orElse(List.of()));
        String prose = r.text();
        Optional<Answer> written = r.label() == ReportLabel.INCOMPLETE ? Optional.empty()
                : summarizer.report(inv, r.text()).filter(Answer::posts);
        if (written.isPresent()) {
            prose = UpdatePolicy.withoutStrangers(written.get().message(), owned);
            UpdatePolicy.cited(String.join(" ", written.get().evidenceIds()), owned).stream()
                    .filter(s -> !cited.contains(s)).forEach(cited::add);
        }
        List<String> next = new ArrayList<>(records.findings(inv).openQuestions());
        proposal.ifPresent(p -> next.addAll(p.unresolved()));
        String cause = proposal.map(p -> p.causeKind() + " on " + p.service()
                + (p.changeId() == null ? "" : " (" + p.changeId() + ")")).orElse(null);
        String text = ResponderText.report(r.label(), cause, prose,
                all.stream().filter(e -> cited.contains(e.seq())).toList(),
                all.stream().filter(e -> !cited.contains(e.seq())).toList(), next);
        jdbc.sql("""
                        insert into reports (investigation_id, label, proposal_seq, verdict, text)
                        values (:i, :label, :p, :v, :text) on conflict (investigation_id) do nothing""")
                .param("i", inv).param("label", r.label().name()).param("p", r.proposalSeq())
                .param("v", r.verdict()).param("text", text).update();
        return savedReport(inv).orElseThrow();
    }

    private Optional<String> savedReport(String inv) {
        return jdbc.sql("select text from reports where investigation_id = :i").param("i", inv)
                .query(String.class).optional();
    }

    private Alert alert(String inv) {
        return jdbc.sql("""
                        select a.summary, i.service, a.triggered_at, a.source_url, i.realm, i.as_of
                        from investigations i join alerts a on a.alert_id = i.primary_alert_id where i.id = :i""")
                .param("i", inv)
                .query((rs, n) -> {
                    Timestamp asOf = rs.getTimestamp(6);
                    return new Alert(rs.getString(1), rs.getString(2), rs.getTimestamp(3).toInstant(),
                            rs.getString(4), new Realm(rs.getString(5), asOf == null ? null : asOf.toInstant()));
                })
                .single();
    }
}
