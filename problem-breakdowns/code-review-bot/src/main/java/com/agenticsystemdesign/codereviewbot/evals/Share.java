package com.agenticsystemdesign.codereviewbot.evals;

/** k of n with its 95 % Wilson interval: with a dozen trials the interval is the result, not the percentage. */
public record Share(int k, int n) {

    private static final double Z = 1.96;

    public double low() {
        return n == 0 ? 0 : Math.max(0, middle() - margin());
    }

    public double high() {
        return n == 0 ? 1 : Math.min(1, middle() + margin());
    }

    private double middle() {
        double p = (double) k / n;
        return (p + Z * Z / (2 * n)) / (1 + Z * Z / n);
    }

    private double margin() {
        double p = (double) k / n;
        return Z * Math.sqrt(p * (1 - p) / n + Z * Z / (4.0 * n * n)) / (1 + Z * Z / n);
    }

    @Override
    public String toString() {
        return n == 0 ? "0/0" : "%d/%d = %.2f [%.2f, %.2f]".formatted(k, n, (double) k / n, low(), high());
    }
}
