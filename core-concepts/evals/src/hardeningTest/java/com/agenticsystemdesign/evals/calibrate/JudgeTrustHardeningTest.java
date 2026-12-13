package com.agenticsystemdesign.evals.calibrate;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.evals.EvalsTest;
import com.agenticsystemdesign.evals.compare.Scorecard;
import com.agenticsystemdesign.evals.grade.Checks;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Trust needs enough validation items, and enough that people failed, for its numbers to mean something. */
@EvalsTest
class JudgeTrustHardeningTest {

    @Autowired
    JudgeTrust trust;

    @Autowired
    JdbcClient jdbc;

    @Test
    void aJudgeValidatedOnTooFewItemsOrTooFewFailuresIsNotTrusted() {
        assertThat(Scorecard.load().judgeTrust()).isEqualTo(new Scorecard.TrustLimits(0.85, 0.10, 10, 3));
        String judge = "judge:probe@" + UUID.randomUUID().toString().substring(0, 8);

        // Perfect scores on a tiny set prove little.
        validated(judge, Checks.OUTCOME_ACCURACY, 4, 2);
        JudgeTrust.Assessment tiny = trust.assess(judge, Checks.OUTCOME_ACCURACY);
        assertThat(tiny.trusted()).isFalse();
        assertThat(tiny.reason()).isEqualTo("validated on 4 items < 10; only 2 human FAIL labels < 3: the false-pass"
                + " rate can't be measured");

        validated(judge, Checks.POLICY_ACCURACY, 15, 2);
        assertThat(trust.assess(judge, Checks.POLICY_ACCURACY).reason())
                .isEqualTo("only 2 human FAIL labels < 3: the false-pass rate can't be measured");

        validated(judge, Checks.CONVEYS_REQUIRED, 10, 3);
        JudgeTrust.Assessment enough = trust.assess(judge, Checks.CONVEYS_REQUIRED);
        assertThat(enough.trusted()).isTrue();
        assertThat(enough.reason())
                .isEqualTo("validated on 10 items: agreement 1.00 >= 0.85, false-pass rate 0.00 <= 0.10");
    }

    /** A VALIDATION measurement on which the judge matched people on every item. */
    private void validated(String judge, String check, int n, int humanFails) {
        jdbc.sql("""
                        insert into calibrations (judge_version, check_name, split, n, human_fails, agreement,
                                                  false_pass_rate, false_fail_rate)
                        values (?, ?, 'VALIDATION', ?, ?, 1.0, 0.0, 0.0)""")
                .params(judge, check, n, humanFails).update();
    }
}
