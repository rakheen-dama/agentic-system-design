package com.agenticsystemdesign.evals.calibrate;

import com.agenticsystemdesign.evals.compare.Scorecard;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Whether a judge may be relied on for a check, read from the calibrations table against the scorecard's
 * {@code judgeTrust} limits ({@link Scorecard#judgeTrust()}).
 *
 * <p>Guarantee: trusted only through a VALIDATION measurement of that exact judge version (model, rubric text,
 * temperature, votes) on at least {@code minItems} items with an agreed human label, at least {@code minHumanFails}
 * of them failed by people, with agreement at least {@code minAgreement} and a false-pass rate at most
 * {@code maxFalsePassRate}. A judge measured only on CALIBRATION items (the ones that guided its rubric) is not
 * trusted, and neither is one measured on too few items, or too few failures for its false-pass rate to mean much.
 */
@Component
public class JudgeTrust {

    private final JdbcClient jdbc;
    private final Scorecard.TrustLimits limits;

    JudgeTrust(JdbcClient jdbc) {
        this.jdbc = jdbc;
        this.limits = Scorecard.load().judgeTrust();
    }

    /**
     * @param trusted       true only when a validation measurement exists and meets the limits
     * @param agreement     share of validation items where the judge matched the human reference (null if never
     *                      measured)
     * @param falsePassRate judge PASS where people said FAIL, over the people's FAILs (null if never measured)
     * @param reason        why it is or isn't trusted, for the report
     */
    public record Assessment(boolean trusted, Double agreement, Double falsePassRate, int n, String reason) { }

    private record Measured(int n, int humanFails, double agreement, Double falsePassRate) { }

    public Assessment assess(String judgeVersionId, String check) {
        Optional<Measured> validation = jdbc.sql("""
                        select n, human_fails, agreement::float8 as agreement,
                               false_pass_rate::float8 as false_pass_rate
                        from calibrations where judge_version = ? and check_name = ? and split = 'VALIDATION'""")
                .params(judgeVersionId, check)
                .query((rs, i) -> new Measured(rs.getInt("n"), rs.getInt("human_fails"), rs.getDouble("agreement"),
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
        } else if (m.n() < limits.minItems()) {
            problems.add("validated on %d items < %d".formatted(m.n(), limits.minItems()));
        }
        if (m.agreement() < limits.minAgreement()) {
            problems.add("agreement %s < %s".formatted(f(m.agreement()), f(limits.minAgreement())));
        }
        if (m.falsePassRate() == null) {
            problems.add("false-pass rate unmeasured: no validation item that people failed");
        } else if (m.humanFails() < limits.minHumanFails()) {
            problems.add("only %d human FAIL labels < %d: the false-pass rate can't be measured"
                    .formatted(m.humanFails(), limits.minHumanFails()));
        } else if (m.falsePassRate() > limits.maxFalsePassRate()) {
            problems.add("false-pass rate %s > %s".formatted(f(m.falsePassRate()), f(limits.maxFalsePassRate())));
        }
        String reason = problems.isEmpty()
                ? "validated on %d items: agreement %s >= %s, false-pass rate %s <= %s".formatted(m.n(),
                        f(m.agreement()), f(limits.minAgreement()), f(m.falsePassRate()),
                        f(limits.maxFalsePassRate()))
                : String.join("; ", problems);
        return new Assessment(problems.isEmpty(), m.agreement(), m.falsePassRate(), m.n(), reason);
    }

    private static String f(double value) {
        return String.format(Locale.ROOT, "%.2f", value);
    }
}
