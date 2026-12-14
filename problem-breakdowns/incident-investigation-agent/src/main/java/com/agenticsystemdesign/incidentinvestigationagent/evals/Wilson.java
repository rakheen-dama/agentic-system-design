package com.agenticsystemdesign.incidentinvestigationagent.evals;

/**
 * Intervals for small eval sets: with 5 cases and 2 trials, "7 of 10" says little without its range. The Wilson
 * score interval stays inside [0, 1] and is honest at 0 and n (unlike p ± 1.96·se); Newcombe's hybrid score
 * interval for the difference of two proportions is built from the two Wilson intervals. 95 % (z = 1.96).
 */
public final class Wilson {

    private static final double Z = 1.96;

    /** @param rate k / n, or null when n = 0 (then the interval is [0, 1]: nothing is known) */
    public record Interval(int k, int n, Double rate, double low, double high) { }

    /** @param difference a's rate minus b's */
    public record Difference(double difference, double low, double high) { }

    private Wilson() { }

    public static Interval of(int k, int n) {
        if (n == 0) {
            return new Interval(0, 0, null, 0, 1);
        }
        double p = (double) k / n;
        double z2 = Z * Z;
        double denominator = 1 + z2 / n;
        double centre = (p + z2 / (2.0 * n)) / denominator;
        double half = Z * Math.sqrt(p * (1 - p) / n + z2 / (4.0 * n * n)) / denominator;
        return new Interval(k, n, p, Math.max(0, centre - half), Math.min(1, centre + half));
    }

    /** Newcombe (1998), method 10; null if either side has no trials. */
    public static Difference difference(Interval a, Interval b) {
        if (a.rate() == null || b.rate() == null) {
            return null;
        }
        double d = a.rate() - b.rate();
        double below = Math.sqrt(Math.pow(a.rate() - a.low(), 2) + Math.pow(b.high() - b.rate(), 2));
        double above = Math.sqrt(Math.pow(a.high() - a.rate(), 2) + Math.pow(b.rate() - b.low(), 2));
        return new Difference(d, Math.max(-1, d - below), Math.min(1, d + above));
    }
}
