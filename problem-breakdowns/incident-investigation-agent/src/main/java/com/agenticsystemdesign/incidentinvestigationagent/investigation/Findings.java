package com.agenticsystemdesign.incidentinvestigationagent.investigation;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * The investigation's working summary, rendered from typed records rather than from the transcript: what was
 * OBSERVED (in evidence), what is only SUSPECTED, what was RULED_OUT, and what each lead came back with. Because the
 * kind is a column, no rewording (a compaction, a Slack update) can make a suspicion sound settled.
 *
 * <p>Guarantee: the summary only says what a saved record says; when the model recorded nothing, it falls back to the
 * latest evidence headlines. {@link #version()} grows with every new record, so the update loop can tell whether
 * there is anything new to tell responders.
 */
public final class Findings {

    /** One {@code findings} row with its cited evidence. */
    public record Finding(int seq, String kind, String statement, List<Integer> evidence) { }

    /** One {@code leads} row; {@code status} ASSIGNED until the subagent reports. */
    public record Lead(int leadNo, String service, String question, String status, String statement,
                       List<Integer> evidence) { }

    private static final int FALLBACK_HEADLINES = 5;

    private final List<Finding> findings;
    private final List<Lead> leads;
    private final Map<Integer, String> headlines;

    /** @param headlines evidence seq → headline, in seq order */
    public Findings(List<Finding> findings, List<Lead> leads, Map<Integer, String> headlines) {
        this.findings = List.copyOf(findings);
        this.leads = List.copyOf(leads);
        this.headlines = Map.copyOf(headlines);
    }

    /** Grows with every finding and every lead that reported: what the update loop compares. */
    public int version() {
        return findings.size() + (int) leads.stream().filter(l -> !"ASSIGNED".equals(l.status())).count();
    }

    public boolean isEmpty() {
        return findings.isEmpty() && leads.isEmpty();
    }

    /** For responders and the report: findings by kind, then leads; else the latest evidence headlines. */
    public String summary() {
        if (isEmpty()) {
            List<Integer> latest = headlines.keySet().stream().sorted().toList();
            latest = latest.subList(Math.max(0, latest.size() - FALLBACK_HEADLINES), latest.size());
            if (latest.isEmpty()) {
                return "Nothing established yet.";
            }
            return "No findings recorded yet. Latest evidence:\n" + latest.stream()
                    .map(s -> "- " + headlines.get(s) + " [" + ref(s) + "]").collect(Collectors.joining("\n"));
        }
        List<String> parts = new ArrayList<>();
        section(parts, "Observed", "OBSERVED");
        section(parts, "Suspected (not verified)", "SUSPECTED");
        section(parts, "Ruled out", "RULED_OUT");
        if (!leads.isEmpty()) {
            parts.add("Leads:\n" + leads.stream().map(Findings::lead).collect(Collectors.joining("\n")));
        }
        return String.join("\n", parts);
    }

    /**
     * What compaction puts in place of the masked turns: the same typed summary, the questions still open, and how to
     * get a masked result back.
     */
    public String stateRecord() {
        List<String> open = openQuestions().stream().map(q -> "- " + q).toList();
        return "Working state, kept by the harness (older tool results above were masked to save room; "
                + "get_evidence reloads any of them):\n" + summary()
                + (open.isEmpty() ? "" : "\nOpen questions:\n" + String.join("\n", open));
    }

    /** The leads that neither established nor ruled out their question (the report's "where to look next"). */
    public List<String> openQuestions() {
        return leads.stream().filter(l -> !"ESTABLISHED".equals(l.status()) && !"RULED_OUT".equals(l.status()))
                .map(l -> l.question() + " (" + l.service() + ")").toList();
    }

    private void section(List<String> parts, String title, String kind) {
        List<String> lines = findings.stream().filter(f -> kind.equals(f.kind()))
                .map(f -> "- " + f.statement() + cites(f.evidence())).toList();
        if (!lines.isEmpty()) {
            parts.add(title + ":\n" + String.join("\n", lines));
        }
    }

    private static String lead(Lead l) {
        String said = l.statement() == null ? "" : ": " + l.statement();
        return "- lead " + l.leadNo() + " (" + l.service() + ", \"" + l.question() + "\") " + l.status() + said
                + cites(l.evidence());
    }

    private static String cites(List<Integer> evidence) {
        return evidence.isEmpty() ? ""
                : " [" + evidence.stream().map(Findings::ref).collect(Collectors.joining(", ")) + "]";
    }

    private static String ref(int seq) {
        return "\"ev-" + seq + "\"";
    }
}
