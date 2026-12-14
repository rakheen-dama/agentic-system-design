package com.agenticsystemdesign.incidentinvestigationagent.notify;

import com.agenticsystemdesign.incidentinvestigationagent.catalog.Relationship;
import com.agenticsystemdesign.incidentinvestigationagent.evidence.Evidence;
import com.agenticsystemdesign.incidentinvestigationagent.sources.Change;
import com.agenticsystemdesign.incidentinvestigationagent.tools.Window;
import java.time.Instant;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The messages code writes for responders, with no model: the initial assessment (facts from the alert and the head
 * start, so it can go out within a minute), the heartbeat, evidence as links, and the report around its label line.
 * Pure.
 */
public final class ResponderText {

    private static final int SHOWN_CHECKS = 10;

    private ResponderText() { }

    /** @param changes the changes in the window, or null when the change system was unavailable */
    public static String initial(String alertSummary, String service, String displayName, Instant alertAt,
                                 String sourceUrl, List<Change> changes, List<Relationship> dependencies,
                                 List<Relationship> dependents, List<Evidence> headStart) {
        String changeLines = changes == null ? "• the change system is unavailable: changes unknown"
                : changes.isEmpty() ? "• none"
                : changes.stream().map(c -> "• %s %s on %s at %s by %s: %s".formatted(c.changeId(), c.kind(),
                        c.service(), Window.at(c.ts(), alertAt), esc(c.author()), esc(shorten(c.summary()))))
                .collect(Collectors.joining("\n"));
        return """
                *Investigating:* %s
                *Service:* %s (%s), alert at %s%s
                *Changes in the 2 h before the alert* (%s and what it depends on):
                %s
                *Dependencies to check:* %s
                *Depended on by:* %s
                *Head start (saved as evidence):* %s
                Facts only so far: no cause is suspected yet. Findings follow in this thread.""".formatted(
                esc(alertSummary), service, esc(displayName), alertAt, sourceUrl == null ? "" : " (<" + sourceUrl + "|alert>)",
                service, changeLines, edges(dependencies, Relationship::target), edges(dependents, Relationship::source),
                headStart.stream().map(Evidence::ref).collect(Collectors.joining(", ")));
    }

    /** "Still investigating", with the working summary's latest line. */
    public static String heartbeat(String findingsSummary) {
        List<String> lines = findingsSummary.lines().map(String::strip).filter(l -> !l.isEmpty()).toList();
        String latest = lines.reversed().stream().filter(l -> l.startsWith("- ")).findFirst()
                .map(l -> l.substring(2)).orElse(lines.isEmpty() ? "nothing established yet" : lines.getLast());
        return "Still investigating. Latest: " + esc(latest);
    }

    /** One line per evidence: its id, headline and, when the source has one, a link to it there. */
    public static String evidence(List<Evidence> cited) {
        return cited.stream().map(e -> "• %s: %s%s".formatted(e.ref(), esc(e.headline()),
                        e.link() == null ? "" : " (<" + e.link() + "|open in " + e.source() + ">)"))
                .collect(Collectors.joining("\n"));
    }

    /** A post: the text, then its evidence as links. */
    public static String withEvidence(String text, List<Evidence> cited) {
        return cited.isEmpty() ? text : text + "\n*Evidence:*\n" + evidence(cited);
    }

    /**
     * The report: the label line and the proposed cause by code, then the prose, the evidence it rests on and,
     * unless the cause was verified, what was checked and where to look next.
     *
     * @param cause   the proposal's structured cause ({@code CONFIG_CHANGE on inventory (C-402)}), or null
     * @param checked the investigation's other evidence, oldest first (the newest are shown)
     * @param next    open questions and what the proposal left unresolved
     */
    public static String report(ReportLabel label, String cause, String prose, List<Evidence> cited,
                                List<Evidence> checked, List<String> next) {
        StringBuilder b = new StringBuilder(label.line()).append('\n');
        if (cause != null) {
            b.append("*Cause:* ").append(esc(cause)).append('\n');
        }
        b.append(esc(prose.strip()));
        if (!cited.isEmpty()) {
            b.append("\n*Evidence:*\n").append(evidence(cited));
        }
        if (label != ReportLabel.LIKELY) {
            List<Evidence> shown = checked.subList(Math.max(0, checked.size() - SHOWN_CHECKS), checked.size());
            b.append("\n*What was checked* (").append(checked.size()).append(" lookups")
                    .append(shown.size() < checked.size() ? ", the latest " + shown.size() : "").append("):\n")
                    .append(shown.isEmpty() ? "• nothing" : evidence(shown));
            b.append("\n*Where to look next:*\n").append(next.isEmpty()
                    ? "• no open question was recorded: start from the suspected and observed findings above"
                    : next.stream().map(n -> "• " + esc(n)).collect(Collectors.joining("\n")));
        }
        return b.toString();
    }

    private static String edges(List<Relationship> edges, Function<Relationship, String> other) {
        return edges.isEmpty() ? "none" : edges.stream().map(r -> other.apply(r) + " (" + r.kind() + ")")
                .collect(Collectors.joining(", "));
    }

    /**
     * Text a model or a source system wrote, made inert for Slack: its three control characters become entities, so
     * it can't make a link ({@code <https://…|label>}), a mention ({@code <!channel>}, {@code <@U…>}) or close one.
     * Only links built here by code (evidence, the alert) are posted as raw mrkdwn.
     */
    static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static String shorten(String s) {
        return s == null ? "" : s.length() <= 120 ? s : s.substring(0, 117) + "...";
    }
}
