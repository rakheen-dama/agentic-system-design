package com.agenticsystemdesign.incidentinvestigationagent.world;

import com.agenticsystemdesign.incidentinvestigationagent.sources.Change;
import com.agenticsystemdesign.incidentinvestigationagent.sources.Commit;
import com.agenticsystemdesign.incidentinvestigationagent.sources.ErrorEvent;
import com.agenticsystemdesign.incidentinvestigationagent.sources.LogLine;
import com.agenticsystemdesign.incidentinvestigationagent.world.Scenario.ChangeSpec;
import com.agenticsystemdesign.incidentinvestigationagent.world.Scenario.CommitSpec;
import com.agenticsystemdesign.incidentinvestigationagent.world.Scenario.ErrorSpec;
import com.agenticsystemdesign.incidentinvestigationagent.world.Scenario.LogSpec;
import com.agenticsystemdesign.incidentinvestigationagent.world.Scenario.MetricSpec;
import com.agenticsystemdesign.incidentinvestigationagent.world.Scenario.Step;
import com.agenticsystemdesign.incidentinvestigationagent.world.WorldRows.FileRow;
import com.agenticsystemdesign.incidentinvestigationagent.world.WorldRows.MetricRow;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns a {@link Scenario} into rows at a real alert time. Pure and deterministic: each spec draws from its own
 * random stream seeded by the scenario id and its position, so the same scenario gives the same values relative to
 * the alert in every realm, and editing one spec doesn't change the others.
 */
public final class ScenarioMaterializer {

    /** Metrics are sampled from T-120 to T+60, every 15 seconds. */
    static final int FROM_MIN = -120;
    static final int TO_MIN = 60;
    static final Duration SAMPLE_EVERY = Duration.ofSeconds(15);

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{(n:(\\d+)-(\\d+)|hex|i)}");

    private ScenarioMaterializer() { }

    /** Everything up to and during the incident: signals from T-120 to T+60, changes and commits before it. */
    public static WorldRows incident(Scenario s, Instant alertAt) {
        List<MetricRow> metrics = new ArrayList<>();
        for (int k = 0; k < s.metrics().size(); k++) {
            metrics.addAll(metric(s.metrics().get(k), alertAt, random(s, "metric", k)));
        }
        List<ErrorEvent> errors = new ArrayList<>();
        for (int k = 0; k < s.errors().size(); k++) {
            errors.addAll(errors(s.errors().get(k), alertAt, random(s, "error", k)));
        }
        return new WorldRows(metrics, errors, logs(s, s.logs(), "log", alertAt), changes(s.changes(), alertAt),
                commits(s.commits(), alertAt),
                s.repoFiles().stream().flatMap(f -> f.shas().stream()
                        .map(sha -> new FileRow(f.repo(), sha, f.path(), f.content()))).toList());
    }

    /**
     * What appears after the incident (fix commit, revert, postmortem), all of it after the scenario's cutoff: a
     * snapshot cut there has none of it.
     */
    public static WorldRows postIncident(Scenario s, Instant alertAt) {
        var post = s.postIncident();
        return new WorldRows(List.of(), List.of(), logs(s, post.logs(), "post-log", alertAt),
                changes(post.changes(), alertAt), commits(post.commits(), alertAt), List.of());
    }

    static List<MetricRow> metric(MetricSpec spec, Instant alertAt, Random random) {
        List<MetricRow> rows = new ArrayList<>();
        Instant end = at(alertAt, TO_MIN);
        for (Instant t = at(alertAt, FROM_MIN); !t.isAfter(end); t = t.plus(SAMPLE_EVERY)) {
            double minute = Duration.between(alertAt, t).toMillis() / 60_000.0;
            double value = shape(spec, minute) * (1 + spec.noise() * random.nextGaussian());
            value = Math.max(0, value);
            if (spec.max() != null) {
                value = Math.min(spec.max(), value);
            }
            rows.add(new MetricRow(spec.service(), spec.series(), t, value));
        }
        return rows;
    }

    /** The series' value at {@code minute} before noise: the baseline, moved by each step in time order. */
    static double shape(MetricSpec spec, double minute) {
        double value = spec.baseline();
        List<Step> steps = spec.steps().stream().sorted(Comparator.comparingDouble(Step::at)).toList();
        for (Step step : steps) {
            if (minute < step.at()) {
                break;
            }
            if (step.ramp() > 0 && minute < step.at() + step.ramp()) {
                return value + (step.to() - value) * (minute - step.at()) / step.ramp();
            }
            value = step.to();
        }
        return value;
    }

    static List<ErrorEvent> errors(ErrorSpec spec, Instant alertAt, Random random) {
        int count = (int) Math.round(spec.perMinute() * (spec.to() - spec.from()));
        List<ErrorEvent> rows = new ArrayList<>();
        for (double minute : spread(count, spec.from(), spec.to(), random)) {
            String release = spec.newRelease() != null && minute >= spec.newRelease().at()
                    ? spec.newRelease().name() : spec.release();
            rows.add(new ErrorEvent(spec.project(), spec.fingerprint(), spec.exception(), spec.message(), spec.stack(),
                    release, at(alertAt, minute)));
        }
        return rows;
    }

    private static List<LogLine> logs(Scenario s, List<LogSpec> specs, String salt, Instant alertAt) {
        List<LogLine> rows = new ArrayList<>();
        for (int k = 0; k < specs.size(); k++) {
            LogSpec spec = specs.get(k);
            Random random = random(s, salt, k);
            List<Double> minutes = spread(spec.count(), spec.from(), spec.to(), random);
            for (int i = 0; i < minutes.size(); i++) {
                String template = spec.templates().get(random.nextInt(spec.templates().size()));
                Map<String, String> fields = new LinkedHashMap<>();
                for (var f : spec.fields().entrySet()) {
                    fields.put(f.getKey(), fill(f.getValue(), i + 1, random));
                }
                rows.add(new LogLine(spec.stream(), spec.level(), at(alertAt, minutes.get(i)),
                        fill(template, i + 1, random), fields));
            }
        }
        return rows;
    }

    private static List<Change> changes(List<ChangeSpec> specs, Instant alertAt) {
        return specs.stream().map(c -> new Change(c.id(), c.kind(), c.service(), at(alertAt, c.at()), c.author(),
                c.summary(), c.ref(), c.before(), c.after())).toList();
    }

    private static List<Commit> commits(List<CommitSpec> specs, Instant alertAt) {
        return specs.stream().map(c -> new Commit(c.repo(), c.sha(), c.parent(), at(alertAt, c.at()),
                c.message(), c.diff())).toList();
    }

    /** {@code count} minutes in [from, to), sorted; one line sits exactly at {@code from}. */
    private static List<Double> spread(int count, double from, double to, Random random) {
        List<Double> minutes = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            minutes.add(count == 1 ? from : from + random.nextDouble() * (to - from));
        }
        minutes.sort(Double::compare);
        return minutes;
    }

    static String fill(String template, int index, Random random) {
        Matcher m = PLACEHOLDER.matcher(template);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String value;
            if (m.group(1).equals("i")) {
                value = Integer.toString(index);
            } else if (m.group(1).equals("hex")) {
                value = "%08x".formatted(random.nextInt());
            } else {
                int lo = Integer.parseInt(m.group(2));
                int hi = Integer.parseInt(m.group(3));
                value = Integer.toString(lo + random.nextInt(hi - lo + 1));
            }
            m.appendReplacement(out, Matcher.quoteReplacement(value));
        }
        m.appendTail(out);
        return out.toString();
    }

    private static Random random(Scenario s, String kind, int index) {
        return new Random((s.id() + "/" + kind + "/" + index).hashCode());
    }

    private static Instant at(Instant alertAt, double minutes) {
        return alertAt.plusMillis(Math.round(minutes * 60_000));
    }
}
