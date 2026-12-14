package com.agenticsystemdesign.incidentinvestigationagent.tools;

import com.agenticsystemdesign.incidentinvestigationagent.sources.Sample;
import java.math.BigDecimal;
import java.math.MathContext;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * A metric series reduced to what an investigator reads off a graph. Pure.
 *
 * <p>The change point is the first <i>sustained</i> departure from the opening level: a sample beyond the threshold
 * with at least three of it and its next three samples beyond it on the same side (one noisy sample is not a change).
 * The threshold is three robust standard deviations of the window's opening quarter, and at least 5 % of its level.
 * The baseline is the median before the change; the current value the median of the last four samples.
 *
 * @param changeAt null when nothing departed for long
 */
public record MetricSummary(double baseline, double current, Instant changeAt, Sample min, Sample max,
                            int samples, long stepSeconds) {

    private static final int RUN = 4;

    public static MetricSummary of(List<Sample> series) {
        int n = series.size();
        if (n == 0) {
            throw new IllegalArgumentException("no samples");
        }
        List<Double> values = series.stream().map(Sample::value).toList();
        List<Double> opening = values.subList(0, Math.min(n, Math.max(RUN, n / 4)));
        double level = median(opening);
        double spread = 1.4826 * median(opening.stream().map(v -> Math.abs(v - level)).toList());
        double threshold = Math.max(Math.max(3 * spread, 0.05 * Math.abs(level)), 1e-9);
        int change = -1;
        for (int i = 0; i + RUN <= n && change < 0; i++) {
            int side = side(values.get(i), level, threshold);
            if (side != 0 && values.subList(i, i + RUN).stream()
                    .filter(v -> side(v, level, threshold) == side).count() >= RUN - 1) {
                change = i;
            }
        }
        double baseline = change > 0 ? median(values.subList(0, change)) : change == 0 ? level : median(values);
        double current = median(values.subList(Math.max(0, n - RUN), n));
        long step = n > 1 ? series.get(1).ts().getEpochSecond() - series.get(0).ts().getEpochSecond() : 0;
        return new MetricSummary(baseline, current, change < 0 ? null : series.get(change).ts(),
                series.stream().min(Comparator.comparingDouble(Sample::value)).orElseThrow(),
                series.stream().max(Comparator.comparingDouble(Sample::value)).orElseThrow(), n, step);
    }

    private static int side(double v, double level, double threshold) {
        return v > level + threshold ? 1 : v < level - threshold ? -1 : 0;
    }

    static double median(List<Double> values) {
        List<Double> sorted = values.stream().sorted().toList();
        int n = sorted.size();
        return n % 2 == 1 ? sorted.get(n / 2) : (sorted.get(n / 2 - 1) + sorted.get(n / 2)) / 2;
    }

    /** {@code 0.004}, {@code 0.38}, {@code 41.5}, {@code 1,350}: three significant figures, no exponent. */
    public static String format(double v) {
        double a = Math.abs(v);
        if (a >= 100) {
            return String.format(Locale.ROOT, "%,.0f", v);
        }
        if (a >= 10) {
            return String.format(Locale.ROOT, "%.1f", v);
        }
        if (a == 0) {
            return "0";
        }
        if (!Double.isFinite(v)) {
            return String.valueOf(v); // never reached from a source (they drop non-finite samples); BigDecimal can't
        }
        return new BigDecimal(v).round(new MathContext(3)).stripTrailingZeros().toPlainString();
    }
}
