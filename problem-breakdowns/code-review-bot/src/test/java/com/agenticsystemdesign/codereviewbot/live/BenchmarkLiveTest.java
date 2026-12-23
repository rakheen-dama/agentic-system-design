package com.agenticsystemdesign.codereviewbot.live;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.codereviewbot.evals.EvalRuns;
import com.agenticsystemdesign.codereviewbot.support.ReviewTestSupport;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.json.JsonMapper;

/**
 * One benchmark run on real models; the report goes to build/evals. Scores are reported, never asserted. Settings:
 * EVAL_SPLIT (TUNING), EVAL_VERSIONS (the active profile; comma-separated), EVAL_TRIALS (1), EVAL_CAP_USD (1).
 */
@Tag("live")
@TestPropertySource(properties = "agent.model.profile=${AGENT_MODEL_PROFILE:mixed}")
class BenchmarkLiveTest extends ReviewTestSupport {

    @Autowired EvalRuns runs;
    @Autowired JsonMapper json;

    @Test
    void runsTheBenchmark() throws Exception {
        String versions = setting("EVAL_VERSIONS", setting("AGENT_MODEL_PROFILE", "mixed"));
        String run = runs.start(setting("EVAL_SPLIT", "TUNING"), List.of(versions.split(",")),
                Integer.parseInt(setting("EVAL_TRIALS", "1")), new BigDecimal(setting("EVAL_CAP_USD", "1")));
        // saved as it goes: a run that is cut off keeps the reviews it paid for
        Path file = Files.createDirectories(Path.of("build/evals")).resolve(run + ".json");
        Awaitility.await().atMost(Duration.ofHours(2)).pollInterval(Duration.ofSeconds(3)).until(() -> {
            EvalRuns.Report sofar = runs.report(run);
            Files.writeString(file, json.writerWithDefaultPrettyPrinter()
                    .writeValueAsString(Map.of("report", sofar, "trials", trials(run))));
            return sofar.status().equals("DONE");
        });

        EvalRuns.Report report = runs.report(run);
        System.out.println("LIVE run: " + run + " " + report.split() + " stopped=" + report.stopped());
        report.versions().forEach(v -> {
            System.out.println("LIVE version: " + v.version() + " trials=" + v.trials() + " incomplete=" + v.incomplete()
                    + " mean=$%.4f total=$%.4f mean=%.0fs max=%.0fs".formatted(v.meanCostUsd(), v.totalCostUsd(),
                            v.meanSeconds(), v.maxSeconds()));
            System.out.println("LIVE   reviewer alone:     " + v.reviewerAlone());
            System.out.println("LIVE   after verification: " + v.afterVerification());
        });
        report.needsAPerson().forEach(u -> System.out.println("LIVE to judge: " + u));
        trials(run).forEach(r -> System.out.println("LIVE trial: " + r));

        assertThat(jdbc.sql("select count(*) from publications p join eval_trials t on t.review_id = p.review_id")
                .query(Integer.class).single()).isZero();
    }

    private List<Map<String, Object>> trials(String run) {
        return jdbc.sql("""
                        select t.version, t.case_id, t.trial, r.outcome, r.cut_short,
                               (select count(*) from model_calls m where m.review_id = r.id) as calls,
                               (select count(*) from experiments x where x.review_id = r.id) as experiments,
                               (select string_agg(f.path || ':' || f.line || ' ' || v.verdict || ': ' || left(v.reason, 220), ' | ')
                                from findings f join verdicts v on v.review_id = f.review_id and v.finding_seq = f.seq
                                where f.review_id = r.id) as findings
                        from eval_trials t join reviews r on r.id = t.review_id where t.run_id = :r and r.status = 'DONE'
                        order by t.version, t.case_id, t.trial""")
                .param("r", run).query().listOfRows();
    }

    private static String setting(String name, String otherwise) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? otherwise : value;
    }
}
