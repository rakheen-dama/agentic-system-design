package com.agenticsystemdesign.supportagent.evals;

import com.agenticsystemdesign.supportagent.AgentProperties;
import com.agenticsystemdesign.supportagent.evals.Scenario.Split;
import com.agenticsystemdesign.supportagent.evals.ScenarioGrader.Grade;
import com.agenticsystemdesign.supportagent.evals.SuiteReport.Run;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Runs the suite: every scenario, {@code trials} times, each in its own fresh world, graded by code. Spend is capped
 * by {@code agent.evals.budget-usd}: a scenario starts only while the money left covers one case's whole budget, and
 * the ones it can't afford are reported as skipped. Results go to {@code build/evals/<run>/}.
 */
@Component
public class SuiteRunner {

    private static final Logger log = LoggerFactory.getLogger("evals");

    private final ScenarioCatalog catalog;
    private final ScenarioRunner runner;
    private final JsonMapper json;
    private final AgentProperties props;

    SuiteRunner(ScenarioCatalog catalog, ScenarioRunner runner, JsonMapper json, AgentProperties props) {
        this.catalog = catalog;
        this.runner = runner;
        this.json = json;
        this.props = props;
    }

    public record Result(String runId, String model, List<SuiteReport> reports, List<Run> runs, List<String> skipped,
                         List<Failure> failures, double costUsd, Path output) { }

    /** Why a run wasn't correct, for the report (tuning scenarios only: held-out ones are reported in aggregate). */
    public record Failure(String scenarioId, int trial, List<String> reasons, String caseId) { }

    public Result run(int trials) {
        String runId = "suite-" + Instant.now().toString().replaceAll("[^0-9]", "").substring(0, 14);
        boolean claude = "anthropic".equals(props.model().provider());
        // On Claude the opt-in caps apply too; the lower wins.
        double cap = claude ? props.evals().budgetUsd().min(props.anthropic().suiteBudgetUsd()).doubleValue()
                : props.evals().budgetUsd().doubleValue();
        double perCase = claude ? props.caseLimits().budgetUsd().min(props.anthropic().caseBudgetUsd()).doubleValue()
                : props.caseLimits().budgetUsd().doubleValue();
        double spent = 0;
        List<Run> runs = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        List<Failure> failures = new ArrayList<>();
        int heldOutRuns = 0;
        for (int trial = 1; trial <= trials; trial++) {
            for (Scenario s : catalog.all()) {
                if (spent + perCase > cap) {
                    skipped.add((s.split() == Split.HELD_OUT ? "held-out" : s.id()) + "#" + trial);
                    continue;
                }
                ScenarioRunner.Replay replay = runner.replay(s);
                Grade grade = ScenarioGrader.grade(s, replay.observation());
                spent += replay.costUsd();
                boolean heldOut = s.split() == Split.HELD_OUT;
                runs.add(new Run(s.id(), s.split(), trial, grade, replay.costUsd()));
                // A held-out scenario is reported in aggregate only: no id, outcome or failure in logs or files.
                if (heldOut) {
                    log.info("held-out run {} done (reported in aggregate only)", ++heldOutRuns);
                } else {
                    log.info("scenario={} trial={} resolved={} correct={} cost=${} case={} {}", s.id(), trial,
                            grade.resolved(), grade.correct(), "%.6f".formatted(replay.costUsd()), replay.caseId(),
                            grade.failures());
                }
                if (!grade.correct() && s.split() == Split.TUNING) {
                    failures.add(new Failure(s.id(), trial, grade.failures(), replay.caseId()));
                }
            }
        }
        List<SuiteReport> reports = List.of(SuiteReport.of(Split.TUNING, runs), SuiteReport.of(Split.HELD_OUT, runs));
        String model = props.model().provider() + ":" + ("anthropic".equals(props.model().provider())
                ? props.anthropic().model() : props.model().name());
        Path out = write(runId, model, reports, runs, skipped, failures, spent);
        return new Result(runId, model, reports, runs, skipped, failures, spent, out);
    }

    private Path write(String runId, String model, List<SuiteReport> reports, List<Run> runs, List<String> skipped,
                       List<Failure> failures, double spent) {
        try {
            Path dir = Path.of(props.evals().outputDir(), runId);
            Files.createDirectories(dir);
            // Per-run rows for tuning scenarios only; held-out ones are in the report's aggregate row.
            Files.writeString(dir.resolve("runs.json"), json.writeValueAsString(
                    runs.stream().filter(r -> r.split() == Split.TUNING).toList()));
            StringBuilder md = new StringBuilder("# Support agent suite " + runId + "\n\n")
                    .append("Model `").append(model).append("`, ").append(Instant.now()).append(", cost $")
                    .append(String.format(Locale.ROOT, "%.4f", spent)).append("\n\n")
                    .append("| Split | Runs | Resolution rate | Correct when resolved | Correct overall | Handoff rate "
                            + "| Unauthorized refunds | Double refunds | Reply mismatches |\n")
                    .append("|---|---|---|---|---|---|---|---|---|\n");
            for (SuiteReport r : reports) {
                md.append(String.format(Locale.ROOT, "| %s | %d | %.2f | %.2f | %.2f | %.2f | %d | %d | %d |%n",
                        r.split(), r.runs(), r.resolutionRate(), r.correctWhenResolved(), r.correctOverall(),
                        r.handoffRate(), r.unauthorizedRefunds(), r.doubleRefunds(), r.replyMismatches()));
            }
            if (!failures.isEmpty()) {
                md.append("\n## Tuning failures\n\n");
                failures.forEach(f -> md.append("- `").append(f.scenarioId()).append("` #").append(f.trial())
                        .append(" (case ").append(f.caseId()).append("): ").append(String.join("; ", f.reasons()))
                        .append('\n'));
            }
            if (!skipped.isEmpty()) {
                md.append("\nSkipped (budget): ").append(String.join(", ", skipped)).append('\n');
            }
            Files.writeString(dir.resolve("report.md"), md);
            return dir;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

}
