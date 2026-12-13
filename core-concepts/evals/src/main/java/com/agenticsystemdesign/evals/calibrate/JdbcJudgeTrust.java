package com.agenticsystemdesign.evals.calibrate;

import com.agenticsystemdesign.evals.seed.Yaml;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Trust in a judge check, read from the calibrations table against the scorecard's {@code judgeTrust} limits.
 *
 * <p>Guarantee: trusted only through a VALIDATION measurement of that exact judge version (model, rubric text,
 * temperature, votes) with agreement at least {@code minAgreement} and a false-pass rate at most
 * {@code maxFalsePassRate}. A judge measured only on CALIBRATION items (the ones that guided its rubric) is not
 * trusted, and neither is one whose false-pass rate couldn't be measured (no item the people failed).
 */
@Component
class JdbcJudgeTrust implements JudgeTrust {

    private final JdbcClient jdbc;
    private final double minAgreement;
    private final double maxFalsePassRate;

    JdbcJudgeTrust(JdbcClient jdbc) {
        this.jdbc = jdbc;
        JsonNode limits = Yaml.read("scorecard.yaml").path("judgeTrust");
        if (!limits.has("minAgreement") || !limits.has("maxFalsePassRate")) {
            throw new IllegalStateException("scorecard.yaml needs judgeTrust.minAgreement and maxFalsePassRate");
        }
        this.minAgreement = limits.get("minAgreement").asDouble();
        this.maxFalsePassRate = limits.get("maxFalsePassRate").asDouble();
    }

    private record Measured(int n, double agreement, Double falsePassRate) { }

    @Override
    public Assessment assess(String judgeVersionId, String check) {
        Optional<Measured> validation = jdbc.sql("""
                        select n, agreement::float8 as agreement, false_pass_rate::float8 as false_pass_rate
                        from calibrations where judge_version = ? and check_name = ? and split = 'VALIDATION'""")
                .params(judgeVersionId, check)
                .query((rs, i) -> new Measured(rs.getInt("n"), rs.getDouble("agreement"),
                        rs.getObject("false_pass_rate", Double.class)))
                .optional();
        if (validation.isEmpty()) {
            boolean calibrationOnly = jdbc.sql("""
                            select count(*) from calibrations where judge_version = ? and check_name = ?""")
                    .params(judgeVersionId, check).query(Long.class).single() > 0;
            return new Assessment(false, null, null, 0, calibrationOnly
                    ? "never validated: measured on CALIBRATION items only, which may have guided its rubric"
                    : "never validated: no measurement for " + judgeVersionId);
        }
        Measured m = validation.get();
        List<String> problems = new ArrayList<>();
        if (m.n() == 0) {
            problems.add("no validation item has an agreed human label");
        }
        if (m.agreement() < minAgreement) {
            problems.add("agreement %s < %s".formatted(f(m.agreement()), f(minAgreement)));
        }
        if (m.falsePassRate() == null) {
            problems.add("false-pass rate unmeasured: no validation item that people failed");
        } else if (m.falsePassRate() > maxFalsePassRate) {
            problems.add("false-pass rate %s > %s".formatted(f(m.falsePassRate()), f(maxFalsePassRate)));
        }
        String reason = problems.isEmpty()
                ? "validated on %d items: agreement %s >= %s, false-pass rate %s <= %s".formatted(m.n(),
                        f(m.agreement()), f(minAgreement), f(m.falsePassRate()), f(maxFalsePassRate))
                : String.join("; ", problems);
        return new Assessment(problems.isEmpty(), m.agreement(), m.falsePassRate(), m.n(), reason);
    }

    private static String f(double value) {
        return String.format(Locale.ROOT, "%.2f", value);
    }
}
