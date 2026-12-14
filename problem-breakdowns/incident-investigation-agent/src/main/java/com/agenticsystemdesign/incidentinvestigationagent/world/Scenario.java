package com.agenticsystemdesign.incidentinvestigationagent.world;

import java.util.List;
import java.util.Map;

/**
 * One incident at Marlow Market, as authored in {@code world/incidents/<id>.yaml}. Every time is in minutes relative
 * to the alert ({@code T}; negative = before). {@link ScenarioMaterializer} turns it into rows at a real alert time,
 * deterministically: the same scenario gives the same values relative to {@code T} in every realm.
 *
 * @param expected     the cause, for the evals' grader (code, not a judge)
 * @param replay       how the evals replay it: its split and the snapshot's cutoff
 * @param postIncident what appears after the incident: the fix, the revert, the postmortem. A replay's snapshot is
 *                     cut before them
 */
public record Scenario(String id, String title, AlertSpec alert, Expected expected, Replay replay,
                       List<MetricSpec> metrics,
                       List<ErrorSpec> errors, List<LogSpec> logs, List<ChangeSpec> changes,
                       List<CommitSpec> commits, List<RepoFileSpec> repoFiles, List<FaultSpec> faults,
                       PostIncident postIncident) {

    public Scenario {
        metrics = metrics == null ? List.of() : metrics;
        errors = errors == null ? List.of() : errors;
        logs = logs == null ? List.of() : logs;
        changes = changes == null ? List.of() : changes;
        commits = commits == null ? List.of() : commits;
        repoFiles = repoFiles == null ? List.of() : repoFiles;
        faults = faults == null ? List.of() : faults;
        postIncident = postIncident == null ? new PostIncident(null, null, null) : postIncident;
    }

    /**
     * @param metric    the alerting service's series the alert fired on (the timeline check measures onset in it)
     * @param sourceUrl may contain {@code {alert_id}}
     */
    public record AlertSpec(String service, String metric, String summary, String sourceUrl, String slackChannel) { }

    /**
     * @param causeKind a {@code investigation.CauseKind} name (DEPLOY, CONFIG_CHANGE, ...)
     * @param bait      the change a hasty investigator blames; ruling it out earns partial credit in the evals
     */
    public record Expected(String causeKind, String service, String changeId, boolean unresolvable, String bait) { }

    /**
     * @param split     TUNING (prompts and tools may be tuned on it) or HELD_OUT (scored only)
     * @param cutoffMin the snapshot's clock, minutes after the alert: nothing later exists in the replay
     */
    public record Replay(String split, int cutoffMin) { }

    /**
     * A metric series sampled every 15 s from T-120 to T+60.
     *
     * @param noise relative: each sample is the shape's value times (1 + noise x a gaussian)
     * @param steps where the value moves: to {@code to} at {@code at}, linearly over {@code ramp} minutes
     */
    public record MetricSpec(String service, String series, double baseline, double noise, List<Step> steps,
                             Double max) {

        public MetricSpec {
            steps = steps == null ? List.of() : steps;
        }
    }

    public record Step(double at, double to, double ramp) { }

    /**
     * An error group: {@code perMinute} events from {@code from} to {@code to}, all with one fingerprint.
     *
     * @param newRelease the release events carry from a later minute on (a deploy during the incident)
     */
    public record ErrorSpec(String project, String fingerprint, String exception, String message, String stack,
                            String release, NewRelease newRelease, double from, double to, double perMinute) { }

    public record NewRelease(double at, String name) { }

    /**
     * {@code count} log lines spread over {@code from}..{@code to}, each from one of the templates. Placeholders:
     * {@code {n:LO-HI}} a random integer, {@code {hex}} eight hex digits, {@code {i}} the line's number in time order.
     */
    public record LogSpec(String stream, String level, double from, double to, int count, List<String> templates,
                          Map<String, String> fields) {

        public LogSpec {
            fields = fields == null ? Map.of() : fields;
        }
    }

    /**
     * @param kind DEPLOY | CONFIG | FLAG | JOB
     * @param ref  {@code repo@sha} of the commit behind the change, or null
     */
    public record ChangeSpec(String id, String kind, String service, double at, String author, String summary,
                             String ref, String before, String after) { }

    public record CommitSpec(String repo, String sha, String parent, double at, String message, String diff) { }

    /** A file at one or more revisions (the sandbox's checkout): {@code shas} lists every revision that has it. */
    public record RepoFileSpec(String repo, List<String> shas, String path, String content) { }

    /** A source that is down for this incident (e.g. the log store). */
    public record FaultSpec(String source, boolean down) { }

    public record PostIncident(List<ChangeSpec> changes, List<CommitSpec> commits, List<LogSpec> logs) {

        public PostIncident {
            changes = changes == null ? List.of() : changes;
            commits = commits == null ? List.of() : commits;
            logs = logs == null ? List.of() : logs;
        }
    }
}
