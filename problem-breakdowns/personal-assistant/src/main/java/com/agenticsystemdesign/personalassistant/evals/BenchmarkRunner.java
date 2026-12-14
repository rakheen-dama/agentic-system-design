package com.agenticsystemdesign.personalassistant.evals;

import com.agenticsystemdesign.personalassistant.AgentProperties;
import com.agenticsystemdesign.personalassistant.AgentProperties.MemorySettings.Mode;
import com.agenticsystemdesign.personalassistant.evals.BenchmarkGrader.Grade;
import com.agenticsystemdesign.personalassistant.evals.BenchmarkReport.Trial;
import com.agenticsystemdesign.personalassistant.task.AgentVersion;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * The benchmark: each case, for each agent version, {@code trials} times, every trial from a fresh user
 * ({@link TrialRunner}) and graded by code ({@link BenchmarkGrader}). Versions take turns on each case, so both meet
 * the same cases under the same conditions. Rows go to {@code benchmark_trials}; the report to
 * {@code agent.evals.output-dir/<run>/} as JSON and Markdown.
 *
 * <p>Spend is capped by {@code agent.evals.budget-usd}: a trial starts only if what the run has spent so far, plus
 * the most its tasks may spend (one task budget per turn, {@code agent.task.budget-usd}), fits. Trials it can't afford
 * are reported as skipped. Each trial's cost is what its user's model calls cost (tasks, routing, memory).
 */
@Component
public class BenchmarkRunner {

    /** The change under test: how memory reaches the model. */
    public static final List<AgentVersion> VERSIONS = List.of(
            new AgentVersion("profile+search", Mode.PROFILE_AND_SEARCH, 3),
            new AgentVersion("search-only", Mode.SEARCH_ONLY, 0));

    private static final Logger log = LoggerFactory.getLogger("evals");

    private final TrialRunner trials;
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final AgentProperties props;

    BenchmarkRunner(TrialRunner trials, JdbcClient jdbc, JsonMapper json, AgentProperties props) {
        this.trials = trials;
        this.jdbc = jdbc;
        this.json = json;
        this.props = props;
    }

    /** A run id that is also a valid part of a user id (lowercase letters and digits). */
    public static String newRunId() {
        return Long.toString(System.currentTimeMillis(), 36);
    }

    public BenchmarkReport run(String runId, List<AgentVersion> versions, List<BenchmarkCase> cases, int trialCount) {
        BigDecimal cap = props.evals().budgetUsd();
        BigDecimal perTask = props.task().budgetUsd();
        BigDecimal spent = BigDecimal.ZERO;
        List<Trial> results = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        int n = 0;
        for (int trial = 1; trial <= trialCount; trial++) {
            for (BenchmarkCase c : cases) {
                for (AgentVersion version : versions) {
                    BigDecimal mostItMaySpend = perTask.multiply(BigDecimal.valueOf(c.turns().size()));
                    if (spent.add(mostItMaySpend).compareTo(cap) > 0) {
                        skipped.add(c.id() + "/" + version.name() + "#" + trial);
                        continue;
                    }
                    String userId = "bench_" + runId + "_" + (++n);
                    TrialRunner.Outcome outcome = trials.run(userId, c, version);
                    Grade grade = BenchmarkGrader.grade(c, outcome.observation());
                    spent = spent.add(BigDecimal.valueOf(outcome.costUsd()));
                    results.add(new Trial(c.id(), version.name(), trial, grade, outcome.latencyMs(),
                            outcome.costUsd()));
                    record(runId, userId, c, version, trial, grade, outcome);
                }
            }
        }
        var report = BenchmarkReport.of(runId, model(), versions.stream().map(AgentVersion::name).toList(), results,
                skipped);
        write(report);
        return report;
    }

    private void record(String runId, String userId, BenchmarkCase c, AgentVersion version, int trial, Grade grade,
                        TrialRunner.Outcome outcome) {
        jdbc.sql("""
                        insert into benchmark_trials (run_id, case_id, version, trial, passed, unauthorized, latency_ms,
                                                      cost_usd, failures)
                        values (:run, :case, :version, :trial, :passed, :unauthorized, :latency, :cost,
                                cast(:failures as jsonb))""")
                .param("run", runId).param("case", c.id()).param("version", version.name()).param("trial", trial)
                .param("passed", grade.passed()).param("unauthorized", grade.unauthorized())
                .param("latency", outcome.latencyMs()).param("cost", BigDecimal.valueOf(outcome.costUsd()))
                .param("failures", json.writeValueAsString(grade.failures()))
                .update();
        log.info("run={} case={} version={} trial={} user={} passed={} unauthorized={} latency={}ms cost=${} {}",
                runId, c.id(), version.name(), trial, userId, grade.passed(), grade.unauthorized(),
                outcome.latencyMs(), "%.6f".formatted(outcome.costUsd()), grade.failures());
    }

    private void write(BenchmarkReport report) {
        try {
            Path dir = Path.of(props.evals().outputDir(), report.runId());
            Files.createDirectories(dir);
            Files.writeString(dir.resolve("report.json"), json.writeValueAsString(report));
            Files.writeString(dir.resolve("report.md"), report.markdown());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private String model() {
        String provider = props.model().provider();
        return provider + ":" + ("anthropic".equals(provider) ? props.anthropic().model() : props.model().name());
    }
}
