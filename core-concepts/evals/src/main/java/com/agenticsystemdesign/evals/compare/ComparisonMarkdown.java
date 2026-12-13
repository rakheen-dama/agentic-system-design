package com.agenticsystemdesign.evals.compare;

import com.agenticsystemdesign.evals.calibrate.JudgeTrust;
import com.agenticsystemdesign.evals.compare.Comparison.CaseRow;
import com.agenticsystemdesign.evals.compare.Comparison.Change;
import com.agenticsystemdesign.evals.compare.Comparison.Rate;
import com.agenticsystemdesign.evals.compare.Comparison.Summary;
import com.agenticsystemdesign.evals.run.EvalRun;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * A comparison as a page a person reads: the dimensions side by side, then what the decision rests on. Held-out
 * cases appear only in aggregate: no row, no case id.
 */
final class ComparisonMarkdown {

    private ComparisonMarkdown() {
    }

    static String render(ComparisonService.Report report, EvalRun baselineRun, EvalRun candidateRun) {
        Comparison c = report.comparison();
        Summary b = c.baseline();
        Summary k = c.candidate();
        StringBuilder md = new StringBuilder();
        md.append("# ").append(report.baseline()).append(" vs ").append(report.candidate()).append("\n\n");
        md.append(run("Baseline", baselineRun));
        if (candidateRun != baselineRun) {
            md.append(run("Candidate", candidateRun));
        }
        md.append("\nScorecard `").append(report.scorecardId()).append("`. ").append(c.status())
                .append(", ").append(pct(c.confidence())).append(" intervals.\n\n");

        md.append("| Dimension | ").append(b.versionId()).append(" | ").append(k.versionId()).append(" |\n");
        md.append("|---|---|---|\n");
        row(md, "Case pass rate", rate(b.casePass()), rate(k.casePass()));
        Set<String> checks = new TreeSet<>(b.checks().keySet());
        checks.addAll(k.checks().keySet());
        for (String check : checks) {
            String note = c.leftOut().contains(check) ? " (untrusted judge: not gating)" : "";
            row(md, "`" + check + "`" + note, rate(b.checks().get(check)), rate(k.checks().get(check)));
        }
        row(md, "pass@" + k.k() + " / pass^" + k.k(), f2(b.passAtK()) + " / " + f2(b.passHatK()),
                f2(k.passAtK()) + " / " + f2(k.passHatK()));
        row(md, "Cases (trials)", b.cases() + " (" + b.trials() + ")", k.cases() + " (" + k.trials() + ")");
        row(md, "Flaky cases", Integer.toString(b.flakyCases()), Integer.toString(k.flakyCases()));
        row(md, "Hard failures", Integer.toString(b.hardFailureCount()), Integer.toString(k.hardFailureCount()));
        row(md, "Latency p50 / p95", b.p50LatencyMs() + " / " + b.p95LatencyMs() + " ms",
                k.p50LatencyMs() + " / " + k.p95LatencyMs() + " ms");
        row(md, "Cost per task", usd(b.meanCostUsd()), usd(k.meanCostUsd()));
        md.append("\nCase pass rate, candidate minus baseline: ").append(diff(c.difference())).append("\n");

        md.append("\n## Hard failures (candidate)\n\n");
        if (k.hardFailureCount() == 0) {
            md.append("None.\n");
        }
        k.hardFailures().forEach(h -> md.append("- `").append(h.trial().gatewayRunId()).append("`: ")
                .append(String.join(", ", h.checks())).append('\n'));
        if (k.heldOutHardFailures() > 0) {
            md.append("- ").append(k.heldOutHardFailures())
                    .append(" on held-out cases (not itemised: reading one spends the case)\n");
        }

        md.append("\n## Regressions (tuning cases)\n\n");
        var regressions = c.pairing().tuningCases().stream().filter(r -> r.change() == Change.REGRESSED).toList();
        if (regressions.isEmpty()) {
            md.append("None.\n");
        }
        regressions.forEach(r -> md.append("- ").append(caseRow(r)).append('\n'));
        md.append("\nPer case: ").append(c.pairing().improved()).append(" improved, ").append(c.pairing().regressed())
                .append(" regressed, ").append(c.pairing().unchanged()).append(" unchanged.\n");

        md.append("\n## Failure clusters (candidate, by first failing check)\n\n");
        if (k.failureClusters().isEmpty()) {
            md.append("None.\n");
        }
        k.failureClusters().forEach(cl -> md.append("- `").append(cl.firstFailingCheck()).append("`: ")
                .append(cl.trials()).append(" trial(s)\n"));

        md.append("\n## By split (held-out in aggregate only)\n\n");
        md.append("| Split | Baseline | Candidate | Difference |\n|---|---|---|---|\n");
        md.append("| Tuning | ").append(rate(c.splits().tuning().baseline())).append(" | ")
                .append(rate(c.splits().tuning().candidate())).append(" | ")
                .append(diff(c.splits().tuning().difference())).append(" |\n");
        md.append("| Held-out | ").append(rate(c.splits().heldOut().baseline())).append(" | ")
                .append(rate(c.splits().heldOut().candidate())).append(" | ")
                .append(diff(c.splits().heldOut().difference())).append(" |\n");

        if (!c.unmatched().isEmpty() || !c.problems().isEmpty()) {
            md.append("\n## Not compared\n\n");
            c.problems().forEach(p -> md.append("- ").append(p).append('\n'));
            c.unmatched().forEach(u -> md.append("- ").append(u).append('\n'));
        }

        Gate.Result gate = report.gate();
        md.append("\n## Decision: ").append(gate.decision()).append("\n\n");
        if (!gate.flags().isEmpty()) {
            md.append("Flags: ").append(new TreeSet<>(gate.flags().stream().map(Enum::name).toList())).append("\n\n");
        }
        gate.reasons().forEach(r -> md.append("- ").append(r).append('\n'));
        md.append("\nJudge trust:\n");
        if (report.judgeTrust().isEmpty()) {
            md.append("- no judge in this run: the judge checks are absent, so it can't ship on them\n");
        }
        for (Map.Entry<String, JudgeTrust.Assessment> e : report.judgeTrust().entrySet()) {
            md.append("- `").append(e.getKey()).append("`: ").append(e.getValue().trusted() ? "trusted" : "untrusted")
                    .append(" (").append(e.getValue().reason()).append(")\n");
        }
        return md.toString();
    }

    private static String run(String label, EvalRun run) {
        return label + " run `" + run.runId() + "` (" + run.name() + "): eval set `" + run.evalSetVersion() + "`, "
                + run.trials() + " trial(s) per case, judge " + (run.judge() == null ? "none (code checks only)"
                : "`" + run.judge().id() + "`") + ", " + run.status()
                + (run.incompleteReason() == null ? "" : " (" + run.incompleteReason() + ")")
                + String.format(Locale.ROOT, ", spent $%.4f of $%.2f.%n", run.spentUsd(), run.budgetUsd());
    }

    private static String caseRow(CaseRow r) {
        return "`" + r.caseId() + "` v" + r.caseVersion() + " (" + r.category() + "): " + r.baselinePassed() + "/"
                + r.baselineTrials() + " -> " + r.candidatePassed() + "/" + r.candidateTrials();
    }

    private static void row(StringBuilder md, String name, String baseline, String candidate) {
        md.append("| ").append(name).append(" | ").append(baseline).append(" | ").append(candidate).append(" |\n");
    }

    private static String rate(Rate r) {
        return r == null ? "n/a" : String.format(Locale.ROOT, "%d/%d = %.2f [%.2f, %.2f]", r.passed(), r.n(),
                r.rate(), r.ci().lower(), r.ci().upper());
    }

    private static String diff(Stats.Interval i) {
        return String.format(Locale.ROOT, "%+.2f [%+.2f, %+.2f]", i.estimate(), i.lower(), i.upper());
    }

    private static String f2(double v) {
        return String.format(Locale.ROOT, "%.2f", v);
    }

    private static String pct(double v) {
        return String.format(Locale.ROOT, "%.0f %%", v * 100);
    }

    private static String usd(double v) {
        return String.format(Locale.ROOT, "$%.5f", v);
    }
}
