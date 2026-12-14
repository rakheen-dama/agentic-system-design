package com.agenticsystemdesign.incidentinvestigationagent.tools;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.joining;

import com.agenticsystemdesign.incidentinvestigationagent.catalog.Note;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.TokenEstimator;
import com.agenticsystemdesign.incidentinvestigationagent.sources.Change;
import com.agenticsystemdesign.incidentinvestigationagent.sources.Commit;
import com.agenticsystemdesign.incidentinvestigationagent.sources.ErrorEvent;
import com.agenticsystemdesign.incidentinvestigationagent.sources.LogPage;
import com.agenticsystemdesign.incidentinvestigationagent.sources.Sample;
import com.agenticsystemdesign.incidentinvestigationagent.tools.LogGroups.Group;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Turns a source's raw answer into a result a small model can read in one go: the lesson's "keep tool results
 * manageable". Pure.
 *
 * <p>Every result starts with a headline written by code (tool, scope, window, counts); facts the harness counted
 * stay outside the {@link Untrusted} wrapper, source text goes inside it; the whole fits the token cap
 * ({@link TokenEstimator}); and when anything was left out, the last line says {@code truncated: true}, what was left
 * out and the exact call that gets more. Big answers shrink in a fixed order: fewer sample lines, then fewer groups.
 */
public final class ResultShaper {

    /** @param headline one line written by code: what evidence citations and Slack updates show */
    public record Shaped(String headline, String body, boolean truncated) { }

    private record Page(List<String> lines, int first, int total, boolean more) {

        int last() {
            return first + lines.size() - 1;
        }
    }

    private static final int MAX_LINE = 300;
    private static final Pattern EXCEPTION = Pattern.compile("\\b(\\w+(?:Exception|Error))\\b");

    private final int budget;

    /** @param budget tokens one result may take */
    public ResultShaper(int budget) {
        this.budget = budget;
    }

    // ── Logs ──────────────────────────────────────────────────────────────────────────────────────────────────────

    /** @param filter how the search was narrowed ({@code ERROR containing "timeout"}), or empty */
    public Shaped logs(String service, String stream, String filter, Window w, LogPage page, Instant alertAt) {
        List<Group> groups = LogGroups.group(stream, page.lines());
        String top = groups.isEmpty() ? "" : "; top %s x %s".formatted(label(groups.getFirst()),
                count(groups.getFirst().count()));
        String headline = "search_logs %s%s, %s: %s lines in %d groups%s".formatted(service, filter, w.label(),
                count(page.total()), groups.size(), top);
        if (groups.isEmpty()) {
            return new Shaped(headline, headline + note(w), false);
        }
        String more = """
                search_logs with "level" or "contains" to narrow, e.g. {"service":"%s","level":"%s","from_min":%d,\
                "to_min":%d}""";
        return fitting(groups.size(), new int[] {3, 1}, (shown, samples) -> {
            List<Group> show = groups.subList(0, shown);
            StringBuilder b = new StringBuilder(headline).append(note(w))
                    .append("\ngroups, most lines first (read one with get_log_group):\n");
            show.forEach(g -> b.append("\"%s\" %s x %s, %s..%s\n".formatted(g.id(), g.level(), count(g.count()),
                    Window.at(g.first(), alertAt), Window.at(g.last(), alertAt))));
            b.append(Untrusted.NOTICE).append('\n').append(Untrusted.wrap("logs", show.stream()
                    .flatMap(g -> g.samples(samples).stream().map(l -> g.id() + ": " + line(l.message())))
                    .collect(joining("\n"))));
            List<String> cut = new ArrayList<>();
            if (shown < groups.size()) {
                List<Group> rest = groups.subList(shown, groups.size());
                cut.add("%d smaller groups (%s lines) not shown".formatted(rest.size(),
                        count(rest.stream().mapToLong(Group::count).sum())));
            }
            if (page.more()) {
                cut.add("grouped the first %s of %s lines".formatted(count(page.lines().size()), count(page.total())));
            }
            String level = shown < groups.size() ? groups.get(shown).level() : groups.getFirst().level();
            return new Shaped(headline, b + truncation(cut, more.formatted(service, level, w.fromMin(), w.toMin())),
                    !cut.isEmpty());
        });
    }

    public Shaped logGroup(Group g, String service, String searchRef, int pageNo, Instant alertAt) {
        List<String> lines = g.lines().stream().map(l -> Window.atSecond(l.ts(), alertAt) + " " + line(l.message()))
                .toList();
        return paged(p -> "get_log_group %s (%s %s, from search %s): lines %d-%d of %s, %s..%s".formatted(g.id(),
                        service, g.level(), searchRef, p.first(), p.last(), count(p.total()),
                        Window.at(g.first(), alertAt), Window.at(g.last(), alertAt)), "logs", lines, pageNo,
                "get_log_group {\"group_id\":\"%s\",\"page\":%d}".formatted(g.id(), pageNo + 1));
    }

    // ── Errors ────────────────────────────────────────────────────────────────────────────────────────────────────

    public Shaped errors(String service, String project, Window w, List<ErrorEvent> events, Instant alertAt) {
        List<List<ErrorEvent>> groups = events.stream()
                .collect(groupingBy(ErrorEvent::fingerprint, LinkedHashMap::new, Collectors.toList()))
                .values().stream().sorted(Comparator.<List<ErrorEvent>>comparingInt(List::size).reversed()).toList();
        String top = groups.isEmpty() ? "" : "; top %s x %s".formatted(simpleName(groups.getFirst().getFirst()
                .exception()), count(groups.getFirst().size()));
        String headline = "get_errors %s (error tracker project %s), %s: %s events in %d groups%s".formatted(service,
                project, w.label(), count(events.size()), groups.size(), top);
        if (groups.isEmpty()) {
            return new Shaped(headline, headline + note(w), false);
        }
        return fitting(groups.size(), new int[] {3, 1, 0}, (shown, frames) -> {
            List<List<ErrorEvent>> show = groups.subList(0, shown);
            StringBuilder b = new StringBuilder(headline).append(note(w)).append("\ngroups, most events first:\n");
            show.forEach(g -> b.append("%s: %s x %s, %s..%s, %s\n".formatted(safe(g.getFirst().fingerprint()),
                    safe(g.getFirst().exception()), count(g.size()), Window.at(g.getFirst().ts(), alertAt),
                    Window.at(g.getLast().ts(), alertAt), releases(g, alertAt))));
            b.append(Untrusted.NOTICE).append('\n').append(Untrusted.wrap("errors", show.stream()
                    .map(g -> safe(g.getFirst().fingerprint()) + ": " + line(g.getFirst().message())
                            + stack(g.getFirst().stack(), frames))
                    .collect(joining("\n"))));
            List<String> cut = shown < groups.size()
                    ? List.of("%d smaller groups not shown".formatted(groups.size() - shown)) : List.of();
            String more = "get_errors over a narrower window, e.g. {\"service\":\"%s\",\"from_min\":%d,\"to_min\":%d}"
                    .formatted(service, w.fromMin(), (w.fromMin() + w.toMin()) / 2);
            return new Shaped(headline, b + truncation(cut, more), !cut.isEmpty());
        });
    }

    // ── Metrics, changes, code, notes ─────────────────────────────────────────────────────────────────────────────

    public Shaped metrics(String service, String metric, Window w, List<Sample> samples, List<String> known,
                          Instant alertAt) {
        String scope = "query_metrics %s %s, %s".formatted(service, metric, w.label());
        if (samples.isEmpty()) {
            String headline = scope + ": no samples";
            return new Shaped(headline, headline + note(w) + (known.isEmpty() ? ""
                    : "\nmetrics %s exports: %s".formatted(service, String.join(", ", known))), false);
        }
        MetricSummary m = MetricSummary.of(samples);
        String headline = scope + ": %s -> %s, %s".formatted(MetricSummary.format(m.baseline()),
                MetricSummary.format(m.current()), m.changeAt() == null ? "no sustained change"
                        : "changed at " + Window.at(m.changeAt(), alertAt));
        return new Shaped(headline, headline + note(w) + """

                baseline: median before the change; now: median of the last minute
                %d samples every %d s; min %s at %s, max %s at %s""".formatted(m.samples(), m.stepSeconds(),
                MetricSummary.format(m.min().value()), Window.at(m.min().ts(), alertAt),
                MetricSummary.format(m.max().value()), Window.at(m.max().ts(), alertAt)), false);
    }

    /** @param scope the service id, or {@code all services}; {@code moreArgs} the scope's part of a follow-up call */
    public Shaped changes(String scope, String moreArgs, Window w, List<Change> changes, Instant alertAt) {
        List<Change> newest = changes.stream().sorted(Comparator.comparing(Change::ts).reversed()).toList();
        Map<String, Long> kinds = new LinkedHashMap<>();
        newest.forEach(c -> kinds.merge(safe(c.kind()), 1L, Long::sum));
        String headline = "get_recent_changes %s, %s: %d changes%s".formatted(scope, w.label(), newest.size(),
                kinds.isEmpty() ? "" : " (" + kinds.entrySet().stream().map(e -> e.getValue() + " " + e.getKey())
                        .collect(joining(", ")) + ")");
        if (newest.isEmpty()) {
            return new Shaped(headline, headline + note(w), false);
        }
        return fitting(newest.size(), new int[] {0}, (shown, unused) -> {
            List<Change> show = newest.subList(0, shown);
            StringBuilder b = new StringBuilder(headline).append(note(w)).append("\nnewest first:\n");
            show.forEach(c -> b.append("%s %s %s %s by %s%s\n".formatted(safe(c.changeId()), safe(c.kind()),
                    safe(c.service()), Window.at(c.ts(), alertAt), safe(c.author()),
                    c.ref() == null ? "" : ", commit " + safe(c.ref()))));
            b.append(Untrusted.NOTICE).append('\n').append(Untrusted.wrap("changes", show.stream()
                    .map(c -> safe(c.changeId()) + ": " + line(c.summary()) + (c.before() == null && c.after() == null
                            ? "" : " | before: " + line(c.before()) + " | after: " + line(c.after())))
                    .collect(joining("\n"))));
            List<String> cut = shown < newest.size()
                    ? List.of("%d older changes not shown".formatted(newest.size() - shown)) : List.of();
            String more = "get_recent_changes {%s\"from_min\":%d,\"to_min\":%d}".formatted(moreArgs, w.fromMin(),
                    -Window.minute(alertAt, show.getLast().ts()));
            return new Shaped(headline, b + truncation(cut, more), !cut.isEmpty());
        });
    }

    public Shaped commit(Change change, Commit c, int pageNo, Instant alertAt) {
        List<String> diff = c.diff() == null ? List.of() : c.diff().lines().toList();
        long added = diff.stream().filter(l -> l.startsWith("+") && !l.startsWith("+++")).count();
        long removed = diff.stream().filter(l -> l.startsWith("-") && !l.startsWith("---")).count();
        String headline = "get_commit_diff %s: %s@%s (parent %s) at %s, +%d -%d lines".formatted(
                safe(change.changeId()), safe(c.repo()), safe(c.sha()), safe(c.parent()), Window.at(c.ts(), alertAt),
                added, removed);
        List<String> lines = new ArrayList<>(List.of("commit message: " + line(c.message()), ""));
        diff.forEach(l -> lines.add(line(l)));
        return paged(p -> headline, "code", lines, pageNo,
                "get_commit_diff {\"change_id\":\"%s\",\"page\":%d}".formatted(safe(change.changeId()), pageNo + 1));
    }

    /** Notes are hints from people's confirmed causes, never evidence: the headline says so. */
    public Shaped notes(String service, List<Note> notes) {
        String headline = "hints from past incidents: check before trusting (%d %s for %s)".formatted(notes.size(),
                notes.size() == 1 ? "note" : "notes", service);
        if (notes.isEmpty()) {
            return new Shaped(headline, headline, false);
        }
        return fitting(notes.size(), new int[] {0}, (shown, unused) -> {
            List<String> cut = shown < notes.size()
                    ? List.of("%d weaker matches not shown".formatted(notes.size() - shown)) : List.of();
            return new Shaped(headline, headline + "\n" + Untrusted.NOTICE + "\n" + Untrusted.wrap("notes",
                    notes.subList(0, shown).stream().map(n -> "note %d (from %s): symptoms: %s | query hint: %s | "
                            .formatted(n.id(), safe(n.investigationId()), line(n.symptoms()), line(n.queryHint()))
                            + "explanation: " + line(n.explanation())).collect(joining("\n")))
                    + truncation(cut, "not available (only the best matches are shown)"), !cut.isEmpty());
        });
    }

    /** A source that didn't answer: said plainly, so nobody reads it as "no errors". */
    public static Shaped unavailable(String title, Window w, String source) {
        String headline = "%s%s: UNAVAILABLE (%s did not answer)".formatted(title, w == null ? "" : ", " + w.label(),
                source);
        return new Shaped(headline, headline + "\nThe " + source + " source did not answer. This is not evidence of "
                + "no errors: nothing is known about " + source + " for this window. Try again later, or check "
                + "another source.", false);
    }

    // ── Fitting under the cap ─────────────────────────────────────────────────────────────────────────────────────

    private interface Render {
        Shaped render(int shown, int detail);
    }

    /**
     * The most items that fit, at the first level of detail (sample lines, stack frames) that shows them all, else
     * at the level that shows the most. Always at least one item, cut hard if need be.
     */
    private Shaped fitting(int items, int[] details, Render render) {
        Shaped best = null;
        int bestShown = 0;
        for (int detail : details) {
            for (int shown = 1; shown <= items; shown++) {
                Shaped s = render.render(shown, detail);
                if (tokens(s.body()) > budget) {
                    break;
                }
                if (shown > bestShown) {
                    best = s;
                    bestShown = shown;
                }
            }
            if (bestShown == items) {
                break;
            }
        }
        return best != null ? best : cut(render.render(1, details[details.length - 1]));
    }

    /** Last resort: whole lines up to the cap, any open wrapper closed, the cut declared. */
    private Shaped cut(Shaped s) {
        StringBuilder b = new StringBuilder();
        boolean open = false;
        for (String l : s.body().split("\n")) {
            if (tokens(b + l) > budget - 60) {
                break;
            }
            open = l.startsWith("<untrusted") || (open && !l.equals("</untrusted>"));
            b.append(l).append('\n');
        }
        return new Shaped(s.headline(), b + (open ? "</untrusted>\n" : "")
                + "truncated: true; cut at the result cap; more: the same tool with a shorter window", true);
    }

    /**
     * One page of source lines under the cap. The frame around them (headline, notice, wrapper, truncation line) is
     * measured at its largest first, so the page gets exactly the room that is left.
     */
    private Shaped paged(Function<Page, String> headline, String source, List<String> lines, int pageNo,
                         String more) {
        Page largest = new Page(List.of(), lines.size(), lines.size(), true);
        Page p = page(lines, pageNo, budget - tokens(pageBody(headline, source, largest, more)) - 2);
        return new Shaped(headline.apply(p), pageBody(headline, source, p, more), p.more());
    }

    private static String pageBody(Function<Page, String> headline, String source, Page p, String more) {
        List<String> cut = p.more() ? List.of("lines %d-%d of %s shown".formatted(p.first(), p.last(),
                count(p.total()))) : List.of();
        return headline.apply(p) + "\n" + Untrusted.NOTICE + "\n" + Untrusted.wrap(source, String.join("\n", p.lines()))
                + truncation(cut, more);
    }

    private Page page(List<String> lines, int pageNo, int room) {
        int start = 0;
        for (int p = 1; ; p++) {
            int end = start;
            int used = 0;
            while (end < lines.size() && (end == start || used + tokens(lines.get(end)) + 1 <= room)) {
                used += tokens(lines.get(end)) + 1;
                end++;
            }
            if (p == pageNo) {
                return new Page(lines.subList(start, end), start + 1, lines.size(), end < lines.size());
            }
            if (end >= lines.size()) {
                throw new InvalidToolCall("page %d is past the last page (%d)".formatted(pageNo, p));
            }
            start = end;
        }
    }

    private static String truncation(List<String> cut, String more) {
        return cut.isEmpty() ? "" : "\ntruncated: true; " + String.join("; ", cut) + "; more: " + more;
    }

    // ── Small formatting ──────────────────────────────────────────────────────────────────────────────────────────

    private static String note(Window w) {
        return w.note().isEmpty() ? "" : "\n(" + w.note() + ")";
    }

    private static String releases(List<ErrorEvent> group, Instant alertAt) {
        Map<String, List<ErrorEvent>> by = group.stream().collect(groupingBy(e -> safe(e.release()),
                LinkedHashMap::new, Collectors.toList()));
        if (by.size() == 1) {
            return "release " + by.keySet().iterator().next();
        }
        return "releases " + by.entrySet().stream().map(e -> "%s x %s from %s".formatted(e.getKey(),
                count(e.getValue().size()), Window.at(e.getValue().getFirst().ts(), alertAt))).collect(joining(", "));
    }

    /** The top frames of a stack: where it was thrown, not the exception's name again. */
    private static String stack(String stack, int frames) {
        if (stack == null || frames == 0) {
            return "";
        }
        return stack.lines().map(String::strip).filter(l -> l.startsWith("at ")).limit(frames)
                .map(l -> "\n  " + line(l)).collect(joining());
    }

    /** A log group's label in a headline: the exception it names (code-checked characters only), else its level. */
    private static String label(Group g) {
        var m = EXCEPTION.matcher(g.fingerprint());
        return m.find() ? m.group(1) : g.level();
    }

    private static String simpleName(String exception) {
        String s = safe(exception);
        return s.substring(s.lastIndexOf('.') + 1);
    }

    /** One line of source text: no line breaks (it can't fake a line of the result), at most {@value MAX_LINE}. */
    static String line(String text) {
        if (text == null) {
            return "";
        }
        String flat = text.replaceAll("\\R", " | ").replaceAll("\\p{Cntrl}", " ");
        return flat.length() <= MAX_LINE ? flat
                : flat.substring(0, MAX_LINE) + "...(+%d chars)".formatted(flat.length() - MAX_LINE);
    }

    /** A name from a source system shown outside the wrapper: identifier characters only. */
    static String safe(String name) {
        if (name == null) {
            return "-";
        }
        String s = name.replaceAll("[^A-Za-z0-9_.@:/+$%-]", "?");
        return s.length() <= 80 ? s : s.substring(0, 80) + "...";
    }

    static String count(long n) {
        return String.format(Locale.ROOT, "%,d", n);
    }

    private static int tokens(String text) {
        return TokenEstimator.estimate(text);
    }
}
