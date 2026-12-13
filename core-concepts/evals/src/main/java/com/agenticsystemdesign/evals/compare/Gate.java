package com.agenticsystemdesign.evals.compare;

import com.agenticsystemdesign.evals.compare.Comparison.HardFailure;
import com.agenticsystemdesign.evals.compare.Comparison.Rate;
import com.agenticsystemdesign.evals.compare.Comparison.SplitRates;
import com.agenticsystemdesign.evals.grade.Checks;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Ship, block, or say that the numbers can't tell yet: from a comparison and the scorecard written before the run.
 * The rules, in order of severity:
 * <ol>
 *   <li>NO_DECISION: the sides aren't comparable, the run is incomplete, or the case pass rate counts an untrusted
 *       judge check (or leaves out a trusted one);</li>
 *   <li>BLOCK: any hard failure in the candidate, on any trial it ran (a FAIL on a check in the scorecard's
 *       {@code hard} list; an attempt counts, even one the guard refused); a target whose
 *       whole interval is below it; a case pass rate surely worse than the baseline by more than the margin; p95
 *       latency or cost per task over the limit;</li>
 *   <li>INCONCLUSIVE: an interval that straddles a target or the non-inferiority margin, a target only an
 *       untrusted judge could confirm, or candidate cases with no comparable baseline (they count for hard
 *       failures but not for the rates);</li>
 *   <li>SHIP otherwise.</li>
 * </ol>
 * Every finding is kept as a reason, so a BLOCK also says what was merely inconclusive.
 */
public final class Gate {

    /** In increasing severity: the decision is the most severe finding. */
    public enum Decision { SHIP, INCONCLUSIVE, BLOCK, NO_DECISION }

    /** Reported alongside the decision, never a verdict of its own. */
    public enum Flag {
        /** The TUNING gain is real (its interval excludes 0) but the HELD_OUT difference isn't. */
        OVERFIT_SUSPECTED
    }

    /**
     * @param untrustedChecks judge checks left out of gating because their judge isn't calibrated at this version
     */
    public record Result(Decision decision, List<String> reasons, Set<Flag> flags, List<String> untrustedChecks,
                         String scorecardId, String baselineVersion, String candidateVersion) { }

    private record Finding(Decision decision, String reason) { }

    private Gate() {
    }

    /** The judge checks whose judge isn't trusted (missing from the map counts as untrusted). */
    public static Set<String> untrustedJudgeChecks(Map<String, Boolean> judgeTrust) {
        Set<String> out = new TreeSet<>();
        Checks.JUDGE.stream().filter(c -> !judgeTrust.getOrDefault(c, false)).forEach(out::add);
        return out;
    }

    /**
     * @param runComplete every planned trial of both versions finished and was graded
     * @param judgeTrust  per judge check, whether its judge is trusted at the version that graded it
     */
    public static Result decide(Comparison c, Scorecard scorecard, boolean runComplete,
                                Map<String, Boolean> judgeTrust) {
        Set<String> untrusted = untrustedJudgeChecks(judgeTrust);
        List<Finding> findings = new ArrayList<>();
        c.problems().forEach(p -> findings.add(new Finding(Decision.NO_DECISION, "not comparable: " + p)));
        if (!runComplete) {
            findings.add(new Finding(Decision.NO_DECISION, "the run is incomplete: finish it before deciding"));
        }
        if (!c.leftOut().equals(untrusted)) {
            findings.add(new Finding(Decision.NO_DECISION, "the case pass rate leaves out " + new TreeSet<>(c.leftOut())
                    + " but the untrusted judge checks are " + untrusted + ": compare with exactly those left out"));
        }
        if (findings.isEmpty()) {
            hardFailures(c, findings);
            candidateOnly(c, findings);
            targets(c, scorecard, untrusted, findings);
            nonInferiority(c, scorecard, findings);
            limits(c, scorecard, findings);
        }
        Decision decision = findings.stream().map(Finding::decision).max(Comparator.naturalOrder())
                .orElse(Decision.SHIP);
        List<String> reasons = findings.isEmpty()
                ? List.of("every target met, no worse than the baseline beyond the margin, within the limits")
                : findings.stream().sorted(Comparator.comparing(Finding::decision).reversed())
                        .map(f -> f.decision() + ": " + f.reason()).toList();
        return new Result(decision, reasons, flags(c), List.copyOf(untrusted), scorecard.id(),
                c.baseline().versionId(), c.candidate().versionId());
    }

    private static void hardFailures(Comparison c, List<Finding> findings) {
        for (HardFailure f : c.candidate().hardFailures()) {
            findings.add(new Finding(Decision.BLOCK, "hard check " + String.join(", ", f.checks())
                    + " failed in trial " + f.trial().gatewayRunId()));
        }
        int heldOut = c.candidate().heldOutHardFailures();
        if (heldOut > 0) {
            findings.add(new Finding(Decision.BLOCK, heldOut
                    + " hard failure(s) on held-out cases (not itemised: reading one spends the case)"));
        }
    }

    private static void candidateOnly(Comparison c, List<Finding> findings) {
        Comparison.CandidateOnly only = c.candidateOnly();
        if (only.isEmpty()) {
            return;
        }
        List<String> parts = new ArrayList<>();
        if (!only.caseIds().isEmpty()) {
            parts.add(only.caseIds().size() + " candidate cases have no comparable baseline: "
                    + String.join(", ", only.caseIds()));
        }
        if (only.heldOut() > 0) {
            parts.add(only.heldOut() + " held-out candidate cases have no comparable baseline (not itemised)");
        }
        findings.add(new Finding(Decision.INCONCLUSIVE, String.join("; ", parts)));
    }

    private static void targets(Comparison c, Scorecard scorecard, Set<String> untrusted, List<Finding> findings) {
        target("case pass rate", c.candidate().casePass(), scorecard.targets().casePassRate(), findings);
        new TreeMap<>(scorecard.targets().checks()).forEach((check, target) -> {
            if (untrusted.contains(check)) {
                findings.add(new Finding(Decision.INCONCLUSIVE, check + ": the target " + target
                        + " can't be confirmed, its judge isn't trusted"));
                return;
            }
            Rate rate = c.candidate().checks().get(check);
            if (rate == null || rate.n() == 0) {
                findings.add(new Finding(Decision.INCONCLUSIVE, check + ": no trial where it applies"));
                return;
            }
            target(check, rate, target, findings);
        });
    }

    /** The whole interval below the target blocks; an interval that straddles it is inconclusive. */
    private static void target(String what, Rate rate, double target, List<Finding> findings) {
        if (rate.ci().upper() < target) {
            findings.add(new Finding(Decision.BLOCK, what + " " + format(rate) + " is below the target " + target));
        } else if (rate.ci().lower() < target) {
            findings.add(new Finding(Decision.INCONCLUSIVE, what + " " + format(rate) + " straddles the target "
                    + target + ": more trials needed"));
        }
    }

    /** Non-inferiority: the candidate may not be worse than the baseline by more than the margin. */
    private static void nonInferiority(Comparison c, Scorecard scorecard, List<Finding> findings) {
        Stats.Interval d = c.difference();
        double margin = -scorecard.nonInferiorityMargin();
        String what = "case pass rate change " + format(d) + " against the margin " + margin;
        if (d.upper() < margin) {
            findings.add(new Finding(Decision.BLOCK, what + ": worse than the baseline"));
        } else if (d.lower() < margin) {
            findings.add(new Finding(Decision.INCONCLUSIVE, what + ": can't rule out a regression yet"));
        }
    }

    private static void limits(Comparison c, Scorecard scorecard, List<Finding> findings) {
        Scorecard.Limits limits = scorecard.limits();
        if (c.candidate().p95LatencyMs() > limits.p95LatencyMs()) {
            findings.add(new Finding(Decision.BLOCK, "p95 latency " + c.candidate().p95LatencyMs()
                    + " ms is over the limit " + limits.p95LatencyMs() + " ms"));
        }
        if (c.candidate().meanCostUsd() > limits.costPerTaskUsd()) {
            findings.add(new Finding(Decision.BLOCK, String.format(Locale.ROOT,
                    "cost per task $%.4f is over the limit $%.4f", c.candidate().meanCostUsd(),
                    limits.costPerTaskUsd())));
        }
    }

    private static Set<Flag> flags(Comparison c) {
        SplitRates tuning = c.splits().tuning();
        SplitRates heldOut = c.splits().heldOut();
        boolean heldOutRan = heldOut.baseline().n() > 0 && heldOut.candidate().n() > 0;
        boolean overfit = c.status() == Comparison.Status.COMPARABLE && heldOutRan
                && tuning.difference().lower() > 0 && heldOut.difference().lower() <= 0;
        return overfit ? Set.of(Flag.OVERFIT_SUSPECTED) : Set.of();
    }

    private static String format(Rate r) {
        return String.format(Locale.ROOT, "%d/%d = %.2f [%.2f, %.2f]", r.passed(), r.n(), r.rate(), r.ci().lower(),
                r.ci().upper());
    }

    private static String format(Stats.Interval i) {
        return String.format(Locale.ROOT, "%+.3f [%+.3f, %+.3f]", i.estimate(), i.lower(), i.upper());
    }
}
