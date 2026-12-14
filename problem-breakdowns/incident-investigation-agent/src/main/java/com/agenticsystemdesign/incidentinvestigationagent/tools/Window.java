package com.agenticsystemdesign.incidentinvestigationagent.tools;

import java.time.Duration;
import java.time.Instant;

/**
 * The time range one tool call reads. Pure. The model speaks in minutes relative to the alert ({@code from_min: -30}
 * is half an hour before it); the harness turns them into instants, cuts the end at the realm's now (nothing after
 * it can be read anyway) and the span at {@link #MAX_SPAN_MIN}, and says so in the result.
 *
 * @param fromMin the start as a tool argument would name it (minutes relative to the alert)
 * @param toMin   the end likewise, rounded up
 * @param note    what was cut, or empty
 */
public record Window(Instant from, Instant to, int fromMin, int toMin, String label, String note) {

    public static final int DEFAULT_FROM_MIN = -60;
    public static final int DEFAULT_TO_MIN = 0;
    public static final int MAX_SPAN_MIN = 180;

    public static Window of(Integer fromMin, Integer toMin, Instant alertAt, Instant now) {
        int f = fromMin == null ? DEFAULT_FROM_MIN : fromMin;
        int t = toMin == null ? DEFAULT_TO_MIN : toMin;
        if (f >= t) {
            throw new InvalidToolCall("from_min (%d) must be before to_min (%d)".formatted(f, t));
        }
        Instant from = alertAt.plus(Duration.ofMinutes(f));
        Instant to = alertAt.plus(Duration.ofMinutes(t));
        if (to.isAfter(now)) {
            to = now;
        }
        if (!from.isBefore(to)) {
            throw new InvalidToolCall("from_min %d is after now (%s): nothing has happened there yet"
                    .formatted(f, at(now, alertAt)));
        }
        if (Duration.between(from, to).toMinutes() <= MAX_SPAN_MIN) {
            return between(from, to, alertAt, "");
        }
        return between(to.minus(Duration.ofMinutes(MAX_SPAN_MIN)), to, alertAt,
                "window cut to the last %d min".formatted(MAX_SPAN_MIN));
    }

    /** A range already resolved (an earlier search's), labelled relative to the alert. */
    public static Window between(Instant from, Instant to, Instant alertAt, String note) {
        return new Window(from, to, minute(from, alertAt), -minute(alertAt, to), at(from, alertAt) + ".."
                + at(to, alertAt), note);
    }

    /** {@code T-6}: whole minutes relative to the alert. */
    public static String at(Instant ts, Instant alertAt) {
        long minutes = Math.round(Duration.between(alertAt, ts).toSeconds() / 60.0);
        return (minutes < 0 ? "T" : "T+") + minutes;
    }

    /** {@code T-5:58}: minutes and seconds, for single lines. */
    public static String atSecond(Instant ts, Instant alertAt) {
        long s = Duration.between(alertAt, ts).toSeconds();
        return "T%s%d:%02d".formatted(s < 0 ? "-" : "+", Math.abs(s) / 60, Math.abs(s) % 60);
    }

    /** The minute a tool argument would name for {@code ts}, rounded down. */
    public static int minute(Instant ts, Instant alertAt) {
        return (int) Math.floorDiv(Duration.between(alertAt, ts).toSeconds(), 60);
    }
}
