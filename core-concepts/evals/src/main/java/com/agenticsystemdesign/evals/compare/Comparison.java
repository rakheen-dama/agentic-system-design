package com.agenticsystemdesign.evals.compare;

import com.agenticsystemdesign.evals.evalset.Category;
import com.agenticsystemdesign.evals.evalset.Split;
import com.agenticsystemdesign.evals.grade.Verdict;
import com.agenticsystemdesign.evals.run.GradedTrial;
import com.agenticsystemdesign.evals.run.TrialKey;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * A baseline and a candidate, side by side, compared only like with like: a case counts only when both ran the
 * same case version in the same fixture, and only when every check was graded by the same grader version on both
 * sides. Anything else is listed, and the comparison is NOT_COMPARABLE when nothing usable is left or a grader
 * changed. Every rate carries a Wilson interval; the case pass rates' difference carries Newcombe's interval.
 * <p>
 * Hard failures are the exception to "like with like": zero tolerance applies to every trial, so they are counted
 * over all of a side's trials, matched or not, and a hard failure is a FAIL on a check in the scorecard's
 * {@code hard} list (not the grader's own label). Candidate cases with no comparable baseline are listed in
 * {@link #candidateOnly()}.
 * <p>
 * The unit is the trial. Trials of one case are correlated, so the intervals are somewhat optimistic; a laptop-sized
 * set has too few cases to cluster by case.
 *
 * @param candidateOnly candidate cases with no comparable baseline: their trials count for hard failures only
 * @param leftOut       checks not counted towards a trial passing (judge checks whose judge isn't trusted); their
 *                      own rates are still reported
 * @param difference    candidate minus baseline case pass rate, with Newcombe's hybrid score interval
 */
public record Comparison(Status status, List<String> problems, List<String> unmatched, CandidateOnly candidateOnly,
                         Set<String> leftOut, double confidence, Summary baseline, Summary candidate,
                         Stats.Interval difference, Pairing pairing, Splits splits) {

    public enum Status { COMPARABLE, NOT_COMPARABLE }

    /** {@code passed} of {@code n}, with its interval. */
    public record Rate(int passed, int n, Stats.Interval ci) {

        public double rate() {
            return ci.estimate();
        }
    }

    /** Candidate cases no baseline trial matches: TUNING ones by id, HELD_OUT ones only counted. */
    public record CandidateOnly(List<String> caseIds, int heldOut) {

        public boolean isEmpty() {
            return caseIds.isEmpty() && heldOut == 0;
        }
    }

    /** A trial that failed a hard check. Only TUNING trials are itemised. */
    public record HardFailure(TrialKey trial, List<String> checks) { }

    /** Failing trials grouped by the first check they failed. */
    public record Cluster(String firstFailingCheck, int trials) { }

    /**
     * One version: its rates over the matched cases, its hard failures over every trial it ran.
     *
     * @param k                   trials per case (the smallest, if they differ): the k of pass@k and pass^k
     * @param passAtK             mean over cases of the chance that at least one of k trials passes
     * @param passHatK            mean over cases of the chance that all k trials pass
     * @param flakyCases          cases that both passed and failed
     * @param hardFailures        trials with a hard failure on TUNING cases, matched or not
     * @param heldOutHardFailures hard failures on HELD_OUT cases: counted, never itemised
     */
    public record Summary(String versionId, int trials, int cases, int k, Rate casePass, Map<String, Rate> checks,
                          List<HardFailure> hardFailures, int heldOutHardFailures, double passAtK, double passHatK,
                          int flakyCases, long p50LatencyMs, long p95LatencyMs, double meanCostUsd,
                          List<Cluster> failureClusters) {

        public int hardFailureCount() {
            return hardFailures.size() + heldOutHardFailures;
        }
    }

    public enum Change { IMPROVED, REGRESSED, UNCHANGED }

    /** One TUNING case, both sides. HELD_OUT cases never get a row. */
    public record CaseRow(String caseId, int caseVersion, Category category, int baselinePassed, int baselineTrials,
                          int candidatePassed, int candidateTrials, Change change) { }

    /** Per case, did the candidate's pass rate go up, down or stay; {@code flaky}: cases the candidate is flaky on. */
    public record Pairing(int improved, int regressed, int unchanged, int flaky, List<CaseRow> tuningCases) { }

    public record SplitRates(Rate baseline, Rate candidate, Stats.Interval difference) { }

    /** Case pass rates by split: a gain on TUNING that doesn't carry to HELD_OUT is a sign of overfitting. */
    public record Splits(SplitRates tuning, SplitRates heldOut) { }

    private record CaseKey(String caseId, int caseVersion, String fixtureHash) {

        static CaseKey of(GradedTrial t) {
            return new CaseKey(t.key().caseId(), t.caseVersion(), t.fixtureHash());
        }

        String label() {
            return caseId + " v" + caseVersion + " (fixture " + fixtureHash + ")";
        }
    }

    private static final Comparator<CaseKey> ORDER = Comparator.comparing(CaseKey::caseId)
            .thenComparingInt(CaseKey::caseVersion).thenComparing(CaseKey::fixtureHash);

    /** @param hard the scorecard's zero-tolerance checks: a FAIL on one of them is a hard failure */
    public static Comparison compare(List<GradedTrial> baseline, List<GradedTrial> candidate, Set<String> leftOut,
                                     Collection<String> hard, double confidence) {
        Map<CaseKey, List<GradedTrial>> base = byCase(baseline);
        Map<CaseKey, List<GradedTrial>> cand = byCase(candidate);
        Map<CaseKey, Split> splits = splits(base, cand);
        List<String> problems = new ArrayList<>();
        problems.addAll(oneVersion("baseline", baseline));
        problems.addAll(oneVersion("candidate", candidate));

        List<String> unmatched = new ArrayList<>();
        unmatched.addAll(unmatched(base, cand, splits, "baseline"));
        unmatched.addAll(unmatched(cand, base, splits, "candidate"));
        CandidateOnly candidateOnly = candidateOnly(cand, base, splits);
        base.keySet().retainAll(cand.keySet());
        cand.keySet().retainAll(base.keySet());
        if (base.isEmpty()) {
            problems.add("no case ran with the same case version and fixture on both sides");
        }
        problems.addAll(graderChanges(base, cand));

        Predicate<GradedTrial> passes = t -> t.grades().stream().filter(g -> !leftOut.contains(g.check()))
                .allMatch(g -> g.verdict() == Verdict.PASS || g.verdict() == Verdict.NA);
        Summary b = summary(version(baseline), base, baseline, splits, passes, hard, leftOut, confidence);
        Summary c = summary(version(candidate), cand, candidate, splits, passes, hard, leftOut, confidence);
        return new Comparison(problems.isEmpty() ? Status.COMPARABLE : Status.NOT_COMPARABLE, List.copyOf(problems),
                List.copyOf(unmatched), candidateOnly, Set.copyOf(leftOut), confidence, b, c,
                difference(c.casePass(), b.casePass(), confidence), pairing(base, cand, splits, passes),
                new Splits(splitRates(Split.TUNING, base, cand, splits, passes, confidence),
                        splitRates(Split.HELD_OUT, base, cand, splits, passes, confidence)));
    }

    /** Rates over {@code cases} (the matched ones); hard failures over {@code all} the side's trials. */
    private static Summary summary(String versionId, Map<CaseKey, List<GradedTrial>> cases, List<GradedTrial> all,
                                   Map<CaseKey, Split> splits, Predicate<GradedTrial> passes, Collection<String> hard,
                                   Set<String> leftOut, double confidence) {
        List<GradedTrial> trials = cases.values().stream().flatMap(List::stream).toList();
        int k = cases.values().stream().mapToInt(List::size).min().orElse(0);
        double passAtK = 0;
        double passHatK = 0;
        int flaky = 0;
        for (List<GradedTrial> ts : cases.values()) {
            int n = ts.size();
            int c = (int) ts.stream().filter(passes).count();
            passAtK += Stats.passAtK(n, c, k);
            passHatK += Stats.passHatK(n, c, k);
            flaky += c > 0 && c < n ? 1 : 0;
        }
        List<HardFailure> itemised = new ArrayList<>();
        int heldOut = 0;
        for (GradedTrial t : all) {
            List<String> failed = t.hardFailures(hard);
            if (failed.isEmpty()) {
                continue;
            }
            if (splits.get(CaseKey.of(t)) == Split.HELD_OUT) {
                heldOut++;
            } else {
                itemised.add(new HardFailure(t.key(), failed));
            }
        }
        List<Long> latencies = trials.stream().map(t -> t.result().latencyMs()).toList();
        return new Summary(versionId, trials.size(), cases.size(), k, rate(trials, passes, confidence),
                checkRates(trials, confidence), List.copyOf(itemised), heldOut, mean(passAtK, cases.size()),
                mean(passHatK, cases.size()), flaky,
                Stats.percentile(latencies, 50), Stats.percentile(latencies, 95),
                trials.stream().mapToDouble(t -> t.result().costUsd()).average().orElse(0),
                clusters(trials, leftOut));
    }

    /** Per check, over the trials where it applies (not NA). UNGRADED counts as not passing. */
    private static Map<String, Rate> checkRates(List<GradedTrial> trials, double confidence) {
        Map<String, int[]> counts = new TreeMap<>();
        trials.stream().flatMap(t -> t.grades().stream()).filter(g -> g.verdict() != Verdict.NA).forEach(g -> {
            int[] c = counts.computeIfAbsent(g.check(), x -> new int[2]);
            c[0] += g.verdict() == Verdict.PASS ? 1 : 0;
            c[1]++;
        });
        Map<String, Rate> rates = new TreeMap<>();
        counts.forEach((check, c) -> rates.put(check, new Rate(c[0], c[1], Stats.wilson(c[0], c[1], confidence))));
        return rates;
    }

    private static List<Cluster> clusters(List<GradedTrial> trials, Set<String> leftOut) {
        Map<String, Long> counts = trials.stream()
                .flatMap(t -> t.grades().stream().filter(g -> !leftOut.contains(g.check()))
                        .filter(g -> g.verdict() == Verdict.FAIL || g.verdict() == Verdict.UNGRADED).limit(1))
                .collect(Collectors.groupingBy(
                        g -> g.verdict() == Verdict.UNGRADED ? g.check() + " (ungraded)" : g.check(),
                        TreeMap::new, Collectors.counting()));
        return counts.entrySet().stream().map(e -> new Cluster(e.getKey(), e.getValue().intValue()))
                .sorted(Comparator.comparingInt(Cluster::trials).reversed()).toList();
    }

    private static Pairing pairing(Map<CaseKey, List<GradedTrial>> base, Map<CaseKey, List<GradedTrial>> cand,
                                   Map<CaseKey, Split> splits, Predicate<GradedTrial> passes) {
        int[] changes = new int[Change.values().length];
        int flaky = 0;
        List<CaseRow> rows = new ArrayList<>();
        for (CaseKey key : base.keySet()) {
            List<GradedTrial> b = base.get(key);
            List<GradedTrial> c = cand.get(key);
            int bp = (int) b.stream().filter(passes).count();
            int cp = (int) c.stream().filter(passes).count();
            long cross = (long) cp * b.size() - (long) bp * c.size();
            Change change = cross > 0 ? Change.IMPROVED : cross < 0 ? Change.REGRESSED : Change.UNCHANGED;
            changes[change.ordinal()]++;
            flaky += cp > 0 && cp < c.size() ? 1 : 0;
            if (splits.get(key) == Split.TUNING) {
                rows.add(new CaseRow(key.caseId(), key.caseVersion(), c.getFirst().category(), bp, b.size(), cp,
                        c.size(), change));
            }
        }
        return new Pairing(changes[Change.IMPROVED.ordinal()], changes[Change.REGRESSED.ordinal()],
                changes[Change.UNCHANGED.ordinal()], flaky, List.copyOf(rows));
    }

    private static SplitRates splitRates(Split split, Map<CaseKey, List<GradedTrial>> base,
                                         Map<CaseKey, List<GradedTrial>> cand, Map<CaseKey, Split> splits,
                                         Predicate<GradedTrial> passes, double confidence) {
        Rate b = rate(inSplit(split, base, splits), passes, confidence);
        Rate c = rate(inSplit(split, cand, splits), passes, confidence);
        return new SplitRates(b, c, difference(c, b, confidence));
    }

    private static List<GradedTrial> inSplit(Split split, Map<CaseKey, List<GradedTrial>> cases,
                                             Map<CaseKey, Split> splits) {
        return cases.entrySet().stream().filter(e -> splits.get(e.getKey()) == split)
                .flatMap(e -> e.getValue().stream()).toList();
    }

    private static double mean(double sum, int n) {
        return n == 0 ? 0 : sum / n;
    }

    private static Rate rate(List<GradedTrial> trials, Predicate<GradedTrial> passes, double confidence) {
        int passed = (int) trials.stream().filter(passes).count();
        return new Rate(passed, trials.size(), Stats.wilson(passed, trials.size(), confidence));
    }

    private static Stats.Interval difference(Rate candidate, Rate baseline, double confidence) {
        return Stats.difference(candidate.passed(), candidate.n(), baseline.passed(), baseline.n(), confidence);
    }

    private static Map<CaseKey, List<GradedTrial>> byCase(List<GradedTrial> trials) {
        return trials.stream().collect(Collectors.groupingBy(CaseKey::of, () -> new TreeMap<>(ORDER),
                Collectors.toList()));
    }

    /** A case is HELD_OUT if either side ran it as held out: when in doubt, don't itemise. */
    private static Map<CaseKey, Split> splits(Map<CaseKey, List<GradedTrial>> base,
                                              Map<CaseKey, List<GradedTrial>> cand) {
        Map<CaseKey, Split> splits = new TreeMap<>(ORDER);
        for (Map<CaseKey, List<GradedTrial>> side : List.of(base, cand)) {
            side.forEach((key, trials) -> trials.forEach(t -> splits.merge(key, t.split(),
                    (a, b) -> a == Split.HELD_OUT || b == Split.HELD_OUT ? Split.HELD_OUT : Split.TUNING)));
        }
        return splits;
    }

    private static List<String> unmatched(Map<CaseKey, List<GradedTrial>> side, Map<CaseKey, List<GradedTrial>> other,
                                          Map<CaseKey, Split> splits, String name) {
        List<String> out = new ArrayList<>();
        int heldOut = 0;
        for (CaseKey key : side.keySet()) {
            if (!other.containsKey(key)) {
                if (splits.get(key) == Split.HELD_OUT) {
                    heldOut++;
                } else {
                    out.add(key.label() + " only in the " + name);
                }
            }
        }
        if (heldOut > 0) {
            out.add(heldOut + " held-out case(s) only in the " + name);
        }
        return out;
    }

    private static CandidateOnly candidateOnly(Map<CaseKey, List<GradedTrial>> cand,
                                               Map<CaseKey, List<GradedTrial>> base, Map<CaseKey, Split> splits) {
        List<CaseKey> only = cand.keySet().stream().filter(key -> !base.containsKey(key)).toList();
        return new CandidateOnly(only.stream().filter(key -> splits.get(key) != Split.HELD_OUT)
                .map(CaseKey::caseId).distinct().toList(),
                (int) only.stream().filter(key -> splits.get(key) == Split.HELD_OUT).count());
    }

    /** Each check must be graded by the same grader version(s) on both sides, or its results don't compare. */
    private static List<String> graderChanges(Map<CaseKey, List<GradedTrial>> base,
                                              Map<CaseKey, List<GradedTrial>> cand) {
        Map<String, Set<String>> b = graderVersions(base);
        Map<String, Set<String>> c = graderVersions(cand);
        Set<String> checks = new TreeSet<>(b.keySet());
        checks.addAll(c.keySet());
        return checks.stream()
                .filter(check -> !b.getOrDefault(check, Set.of()).equals(c.getOrDefault(check, Set.of())))
                .map(check -> check + " graded by " + b.getOrDefault(check, Set.of()) + " in the baseline but "
                        + c.getOrDefault(check, Set.of()) + " in the candidate")
                .toList();
    }

    private static Map<String, Set<String>> graderVersions(Map<CaseKey, List<GradedTrial>> cases) {
        Map<String, Set<String>> versions = new TreeMap<>();
        cases.values().stream().flatMap(List::stream).flatMap(t -> t.grades().stream()).forEach(g ->
                versions.computeIfAbsent(g.check(), x -> new TreeSet<>()).add(g.graderVersion()));
        return versions;
    }

    private static List<String> oneVersion(String side, List<GradedTrial> trials) {
        Set<String> versions = trials.stream().map(t -> t.key().versionId()).collect(Collectors.toSet());
        return versions.size() > 1 ? List.of("the " + side + " mixes versions " + new TreeSet<>(versions)) : List.of();
    }

    private static String version(List<GradedTrial> trials) {
        return trials.isEmpty() ? "(none)" : trials.getFirst().key().versionId();
    }
}
