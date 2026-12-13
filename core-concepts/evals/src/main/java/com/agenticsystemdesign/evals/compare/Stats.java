package com.agenticsystemdesign.evals.compare;

import java.util.List;

/**
 * The statistics a comparison needs, and no more. Every rate in a report carries an interval, because with a few
 * dozen trials a 5-point difference is usually noise.
 */
public final class Stats {

    private Stats() {
    }

    /** A rate (or a difference of rates) and its confidence interval. */
    public record Interval(double estimate, double lower, double upper) {

        public boolean contains(double x) {
            return lower <= x && x <= upper;
        }
    }

    /**
     * The Wilson score interval for {@code successes} out of {@code n}. Unlike the textbook p &plusmn; z&middot;SE it
     * stays inside [0, 1] and is honest at 0/n and n/n, which small eval sets hit all the time.
     * Source: E. B. Wilson, "Probable inference, the law of succession, and statistical inference", JASA 22 (1927);
     * method 3 in R. G. Newcombe, "Two-sided confidence intervals for the single proportion: comparison of seven
     * methods", Statistics in Medicine 17 (1998) 857-872. With no trials the interval is [0, 1]: nothing is known.
     */
    public static Interval wilson(int successes, int n, double confidence) {
        if (n == 0) {
            return new Interval(0, 0, 1);
        }
        double z = z(confidence);
        double p = (double) successes / n;
        double z2n = z * z / n;
        double centre = (p + z2n / 2) / (1 + z2n);
        double half = z / (1 + z2n) * Math.sqrt(p * (1 - p) / n + z2n / (4.0 * n));
        // At 0/n and n/n the bound is exactly 0 or 1; computing it would leave a rounding error.
        double lower = successes == 0 ? 0 : Math.max(0, centre - half);
        double upper = successes == n ? 1 : Math.min(1, centre + half);
        return new Interval(p, lower, upper);
    }

    /**
     * Newcombe's hybrid score interval for the difference of two independent proportions, p1 - p2: it combines each
     * side's Wilson interval. Source: R. G. Newcombe, "Interval estimation for the difference between independent
     * proportions: comparison of eleven methods", Statistics in Medicine 17 (1998) 873-890, method 10.
     */
    public static Interval difference(int s1, int n1, int s2, int n2, double confidence) {
        Interval a = wilson(s1, n1, confidence);
        Interval b = wilson(s2, n2, confidence);
        double d = a.estimate() - b.estimate();
        double below = Math.sqrt(sq(a.estimate() - a.lower()) + sq(b.upper() - b.estimate()));
        double above = Math.sqrt(sq(a.upper() - a.estimate()) + sq(b.estimate() - b.lower()));
        return new Interval(d, d - below, d + above);
    }

    /**
     * pass@k: the chance that at least one of k trials passes, estimated without bias from n trials with c passes as
     * 1 - C(n-c, k) / C(n, k). Source: M. Chen et al., "Evaluating Large Language Models Trained on Code" (2021),
     * computed as their numerically stable product.
     */
    public static double passAtK(int n, int c, int k) {
        requireK(n, c, k);
        if (n - c < k) {
            return 1.0;
        }
        double allFail = 1.0;
        for (int i = n - c + 1; i <= n; i++) {
            allFail *= 1.0 - (double) k / i;
        }
        return 1.0 - allFail;
    }

    /**
     * pass^k: the chance that all k trials pass, C(c, k) / C(n, k): what a customer who asks k times sees. For a
     * flaky case it falls far below pass@k. Source: S. Yao et al., "tau-bench: A Benchmark for Tool-Agent-User
     * Interaction in Real-World Domains" (2024).
     */
    public static double passHatK(int n, int c, int k) {
        requireK(n, c, k);
        double all = 1.0;
        for (int i = 0; i < k; i++) {
            all *= (double) (c - i) / (n - i);
        }
        return Math.max(0, all);
    }

    /** The nearest-rank percentile ({@code p} in (0, 100]) of the values; 0 when there are none. */
    public static long percentile(List<Long> values, double p) {
        if (values.isEmpty()) {
            return 0;
        }
        List<Long> sorted = values.stream().sorted().toList();
        int rank = (int) Math.ceil(p / 100.0 * sorted.size());
        return sorted.get(Math.max(0, rank - 1));
    }

    /** The two-sided standard normal quantile for the confidence levels a scorecard may name. */
    static double z(double confidence) {
        if (Math.abs(confidence - 0.90) < 1e-9) {
            return 1.6448536269514722;
        }
        if (Math.abs(confidence - 0.95) < 1e-9) {
            return 1.959963984540054;
        }
        if (Math.abs(confidence - 0.99) < 1e-9) {
            return 2.5758293035489004;
        }
        throw new IllegalArgumentException("confidence must be 0.90, 0.95 or 0.99, not " + confidence);
    }

    private static void requireK(int n, int c, int k) {
        if (k < 1 || k > n || c < 0 || c > n) {
            throw new IllegalArgumentException("need 1 <= k <= n and 0 <= c <= n (n=" + n + ", c=" + c + ", k=" + k
                    + ")");
        }
    }

    private static double sq(double x) {
        return x * x;
    }
}
