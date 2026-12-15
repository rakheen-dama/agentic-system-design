package com.agenticsystemdesign.incidentinvestigationagent.verify;

import com.agenticsystemdesign.incidentinvestigationagent.sources.Sample;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * The first check on a proposed cause, done by code: a change can't have caused errors that began before it went
 * out. Guarantee: a cited change that went out after the onset of the alerting service's symptom (beyond a minute's
 * tolerance for clock skew and rollout), or that doesn't exist at all, is CONTRADICTED, whatever the model believes.
 * One that went out before the onset is SUPPORTED (it could have started them: necessary, not sufficient); when the
 * onset can't be measured the timeline is UNRESOLVED, and the report can't say LIKELY.
 *
 * <p>Onset is measured, not asked for: the first sustained departure of the metric the alert fired on (its error
 * ratio, latency or failure rate) from its baseline (the lower quartile of the window, so the incident's samples
 * usually don't drag it up; a heuristic: an incident that fills most of the window raises it and can hide the onset),
 * sustained meaning {@link #SUSTAINED} samples in a row.
 */
public final class TimelineCheck {

    public static final Duration TOLERANCE = Duration.ofMinutes(1);
    static final int SUSTAINED = 3;

    /** When the symptom began, and from what to what. */
    public record Onset(Instant at, double baseline, double threshold) { }

    /** The timeline's verdict and why: SUPPORTED, CONTRADICTED, or UNRESOLVED when it couldn't tell. */
    public record Result(VerdictKind verdict, String reason) {

        public static Result undecided(String why) {
            return new Result(VerdictKind.UNRESOLVED, "the timeline couldn't be checked: " + why);
        }
    }

    private TimelineCheck() { }

    /** The first run of {@link #SUSTAINED} samples above three times the baseline (plus a floor for zero baselines). */
    public static Optional<Onset> onset(List<Sample> samples) {
        if (samples.size() < SUSTAINED * 2) {
            return Optional.empty();
        }
        List<Double> sorted = samples.stream().map(Sample::value).sorted().toList();
        double baseline = sorted.get(sorted.size() / 4);
        double threshold = baseline * 3 + 1e-3;
        int run = 0;
        for (int i = 0; i < samples.size(); i++) {
            run = samples.get(i).value() > threshold ? run + 1 : 0;
            if (run == SUSTAINED) {
                return Optional.of(new Onset(samples.get(i - SUSTAINED + 1).ts(), baseline, threshold));
            }
        }
        return Optional.empty();
    }

    /**
     * @param changeAt when the cited change went out, or null if the change history has no such change
     * @param onset    the symptom's onset, or null if it couldn't be measured
     */
    public static Result check(String changeId, Instant changeAt, Onset onset) {
        if (changeAt == null) {
            return new Result(VerdictKind.CONTRADICTED, "the change history has no change " + changeId);
        }
        if (onset == null) {
            return Result.undecided("the symptom's metric shows no sustained departure from its baseline");
        }
        if (changeAt.isAfter(onset.at().plus(TOLERANCE))) {
            long minutes = Duration.between(onset.at(), changeAt).toSeconds() / 60;
            String when = "%s went out at %s, %d min after the errors began (%s)".formatted(changeId, changeAt,
                    minutes, onset.at());
            return new Result(VerdictKind.CONTRADICTED, when + ": it can't have started them");
        }
        String when = "%s went out at %s, by the time the errors began (%s)".formatted(changeId, changeAt, onset.at());
        return new Result(VerdictKind.SUPPORTED, when + ": it could have started them");
    }
}
