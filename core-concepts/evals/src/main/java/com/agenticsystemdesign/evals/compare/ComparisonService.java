package com.agenticsystemdesign.evals.compare;

import com.agenticsystemdesign.evals.agent.SystemVersion;
import com.agenticsystemdesign.evals.calibrate.JudgeTrust;
import com.agenticsystemdesign.evals.grade.Checks;
import com.agenticsystemdesign.evals.grade.JudgeVersion;
import com.agenticsystemdesign.evals.run.EvalRun;
import com.agenticsystemdesign.evals.run.GradedTrial;
import com.agenticsystemdesign.evals.run.Runs;
import com.agenticsystemdesign.evals.run.TrialStore;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * A baseline against a candidate, from recorded trials, decided by the gate against the scorecard written before
 * the run. Judge checks count only where the judge that graded them is trusted at that exact version; with no judge
 * (a code-only run) they are absent, so the run can block but never ship on them. Every report is stored
 * (comparison_reports) and written to {@code build/evals/} as JSON and as a readable Markdown table.
 */
@Component
public class ComparisonService {

    private static final JsonMapper JSON = JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build();

    private final Runs runs;
    private final TrialStore trials;
    private final JudgeTrust trust;
    private final JdbcClient jdbc;
    private final Path outputDir;

    public ComparisonService(Runs runs, TrialStore trials, JudgeTrust trust, JdbcClient jdbc) {
        this.runs = runs;
        this.trials = trials;
        this.trust = trust;
        this.jdbc = jdbc;
        this.outputDir = Path.of("build", "evals");
    }

    /**
     * @param judgeTrust per judge check, the trust the gate used (absent when the run had no judge)
     */
    public record Report(String reportId, String baselineRunId, String candidateRunId, String baseline,
                         String candidate, Gate.Decision decision, Gate.Result gate, Comparison comparison,
                         Map<String, JudgeTrust.Assessment> judgeTrust, String scorecardId, String json,
                         String markdown) { }

    /** Two versions of one run. */
    public Report compare(String runId, String baselineName, String candidateName) {
        return compare(runId, baselineName, runId, candidateName);
    }

    /** Two versions from two runs: they compare only on cases run at the same version in the same world. */
    public Report compare(String baselineRunId, String baselineName, String candidateRunId, String candidateName) {
        EvalRun baselineRun = load(baselineRunId);
        EvalRun candidateRun = baselineRunId.equals(candidateRunId) ? baselineRun : load(candidateRunId);
        SystemVersion baseline = baselineRun.versionNamed(baselineName);
        SystemVersion candidate = candidateRun.versionNamed(candidateName);

        Map<String, JudgeTrust.Assessment> assessments = assess(baselineRun.judge(), candidateRun.judge());
        Map<String, Boolean> trusted = new LinkedHashMap<>();
        assessments.forEach((check, a) -> trusted.put(check, a.trusted()));
        Set<String> leftOut = Gate.untrustedJudgeChecks(trusted);

        Scorecard scorecard = Scorecard.load();
        List<GradedTrial> baselineTrials = trials.graded(baselineRunId);
        List<GradedTrial> candidateTrials = baselineRun == candidateRun ? baselineTrials
                : trials.graded(candidateRunId);
        Comparison comparison = Comparison.compare(of(baselineTrials, baseline), of(candidateTrials, candidate),
                leftOut, scorecard.hard(), scorecard.confidence());
        boolean complete = baselineRun.status() == EvalRun.Status.COMPLETE
                && candidateRun.status() == EvalRun.Status.COMPLETE;
        Gate.Result gate = Gate.decide(comparison, scorecard, complete, trusted);

        String base = (baselineRunId.equals(candidateRunId) ? candidateRunId
                : baselineRunId + "-" + candidateRunId) + "-" + baselineName + "-vs-" + candidateName;
        Report report = new Report("report-" + UUID.randomUUID().toString().substring(0, 8), baselineRunId,
                candidateRunId, baselineName, candidateName, gate.decision(), gate, comparison, assessments,
                scorecard.id(), outputDir.resolve(base + ".json").toString(),
                outputDir.resolve(base + ".md").toString());
        String body = JSON.writeValueAsString(report);
        jdbc.sql("""
                        insert into comparison_reports (report_id, run_id, baseline, candidate, decision, body)
                        values (?, ?, ?, ?, ?, cast(? as jsonb))""")
                .params(report.reportId(), candidateRunId, baseline.id(), candidate.id(), gate.decision().name(), body)
                .update();
        write(Path.of(report.json()), body);
        write(Path.of(report.markdown()), ComparisonMarkdown.render(report, baselineRun, candidateRun));
        return report;
    }

    /**
     * Trusted only when every judge involved is trusted on the check. A side without a judge leaves the judge
     * checks out of the map: absent counts as untrusted.
     */
    private Map<String, JudgeTrust.Assessment> assess(JudgeVersion baselineJudge, JudgeVersion candidateJudge) {
        Map<String, JudgeTrust.Assessment> out = new LinkedHashMap<>();
        if (baselineJudge == null || candidateJudge == null) {
            return out;
        }
        for (String check : Checks.JUDGE) {
            JudgeTrust.Assessment a = trust.assess(candidateJudge.id(), check);
            if (!baselineJudge.id().equals(candidateJudge.id()) && a.trusted()) {
                JudgeTrust.Assessment b = trust.assess(baselineJudge.id(), check);
                a = b.trusted() ? a : b;
            }
            out.put(check, a);
        }
        return out;
    }

    private static List<GradedTrial> of(List<GradedTrial> trials, SystemVersion version) {
        return trials.stream().filter(t -> t.key().versionId().equals(version.id())).toList();
    }

    private EvalRun load(String runId) {
        return runs.load(runId).orElseThrow(() -> new IllegalArgumentException("no run " + runId));
    }

    private static void write(Path file, String text) {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, text);
        } catch (IOException e) {
            throw new UncheckedIOException("can't write " + file, e);
        }
    }
}
