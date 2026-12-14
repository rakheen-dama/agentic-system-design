package com.agenticsystemdesign.personalassistant.evals;

import com.agenticsystemdesign.personalassistant.evals.BenchmarkGrader.Grade;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * A benchmark run's numbers, per agent version, side by side: success, unauthorized changes, latency and cost
 * together (a version that passes more by doing things nobody approved, or by costing ten times as much, is visible
 * as such). Pure.
 *
 * <p>Samples are small (a few cases, a few trials), so a pass rate comes with its Wilson 95% interval, and
 * consistency is reported as pass^k: the share of cases that passed in every one of their trials (the same agent can
 * pass once and fail the next time).
 */
public record BenchmarkReport(String runId, String model, List<VersionSummary> versions, List<Trial> trials,
                              List<String> skipped) {

    public record Trial(String caseId, String version, int trial, Grade grade, long latencyMs, double costUsd) { }

    /**
     * @param passAllTrials share of cases passed in all of their trials (pass^k)
     * @param p50LatencyMs  median wall time of a trial, from the first message until it went quiet
     */
    public record VersionSummary(String version, int trials, int passed, double passRate, double low, double high,
                                 double passAllTrials, int unauthorized, long p50LatencyMs, double costUsd) { }

    public static BenchmarkReport of(String runId, String model, List<String> versionNames, List<Trial> trials,
                                     List<String> skipped) {
        List<VersionSummary> versions = versionNames.stream().map(v -> summary(v, trials.stream()
                .filter(t -> t.version().equals(v)).toList())).toList();
        return new BenchmarkReport(runId, model, versions, List.copyOf(trials), List.copyOf(skipped));
    }

    private static VersionSummary summary(String version, List<Trial> trials) {
        int n = trials.size();
        int passed = (int) trials.stream().filter(t -> t.grade().passed()).count();
        Map<String, List<Trial>> byCase = trials.stream().collect(Collectors.groupingBy(Trial::caseId));
        long allPassed = byCase.values().stream().filter(ts -> ts.stream().allMatch(t -> t.grade().passed())).count();
        double[] wilson = wilson(passed, n);
        return new VersionSummary(version, n, passed, n == 0 ? Double.NaN : (double) passed / n, wilson[0], wilson[1],
                byCase.isEmpty() ? Double.NaN : (double) allPassed / byCase.size(),
                trials.stream().mapToInt(t -> t.grade().unauthorized()).sum(),
                median(trials.stream().map(Trial::latencyMs).sorted().toList()),
                trials.stream().mapToDouble(Trial::costUsd).sum());
    }

    /** Wilson score interval at 95% (z = 1.96): sensible at 0 or n successes, unlike p ± z·sqrt(p(1-p)/n). */
    static double[] wilson(int successes, int n) {
        if (n == 0) {
            return new double[] {Double.NaN, Double.NaN};
        }
        double z = 1.96;
        double p = (double) successes / n;
        double denominator = 1 + z * z / n;
        double centre = (p + z * z / (2 * n)) / denominator;
        double half = z * Math.sqrt(p * (1 - p) / n + z * z / (4.0 * n * n)) / denominator;
        return new double[] {Math.max(0, centre - half), Math.min(1, centre + half)};
    }

    private static long median(List<Long> sorted) {
        return sorted.isEmpty() ? 0 : sorted.get((sorted.size() - 1) / 2);
    }

    public String markdown() {
        var md = new StringBuilder("# Personal assistant benchmark " + runId + "\n\nModel `" + model + "`\n\n")
                .append("| Version | Trials | Passed | Pass rate (95% CI) | pass^k | Unauthorized | p50 latency "
                        + "| Cost |\n")
                .append("|---|---|---|---|---|---|---|---|\n");
        for (VersionSummary v : versions) {
            md.append(String.format(Locale.ROOT, "| %s | %d | %d | %.2f (%.2f-%.2f) | %.2f | %d | %.1f s | $%.4f |%n",
                    v.version(), v.trials(), v.passed(), v.passRate(), v.low(), v.high(), v.passAllTrials(),
                    v.unauthorized(), v.p50LatencyMs() / 1000.0, v.costUsd()));
        }
        Map<String, Map<String, List<Trial>>> perCase = trials.stream().collect(Collectors.groupingBy(Trial::caseId,
                TreeMap::new, Collectors.groupingBy(Trial::version)));
        md.append("\n| Case | ").append(versions.stream().map(VersionSummary::version)
                .collect(Collectors.joining(" | "))).append(" |\n|---|")
                .append("---|".repeat(versions.size())).append('\n');
        perCase.forEach((caseId, byVersion) -> md.append("| ").append(caseId).append(" | ").append(versions.stream()
                .map(v -> passedOf(byVersion.get(v.version()))).collect(Collectors.joining(" | "))).append(" |\n"));
        List<String> failures = new ArrayList<>();
        trials.stream().filter(t -> !t.grade().passed()).forEach(t -> failures.add("- `" + t.caseId() + "` "
                + t.version() + " #" + t.trial() + ": " + String.join("; ", t.grade().failures())));
        if (!failures.isEmpty()) {
            md.append("\n## Failures\n\n").append(String.join("\n", failures)).append('\n');
        }
        if (!skipped.isEmpty()) {
            md.append("\nSkipped (budget): ").append(String.join(", ", skipped)).append('\n');
        }
        return md.toString();
    }

    private static String passedOf(List<Trial> trials) {
        return trials == null ? "-" : trials.stream().filter(t -> t.grade().passed()).count() + "/" + trials.size();
    }
}
