package com.agenticsystemdesign.evals.compare;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;

/** The statistics against published reference values, and the estimators' edge cases. */
class StatsHardeningTest {

    /** Newcombe (1998), "Two-sided confidence intervals for the single proportion", Table I, method 3 (score). */
    @ParameterizedTest
    @CsvSource({"81, 263, 0.2553, 0.3662", "15, 148, 0.0624, 0.1605", "0, 20, 0.0000, 0.1611",
            "1, 29, 0.0061, 0.1718"})
    void wilsonMatchesNewcombesTable(int x, int n, double lower, double upper) {
        Stats.Interval ci = Stats.wilson(x, n, 0.95);
        assertThat(ci.lower()).isCloseTo(lower, within(0.00005));
        assertThat(ci.upper()).isCloseTo(upper, within(0.00005));
    }

    /**
     * Newcombe (1998), "Interval estimation for the difference between independent proportions", Table II,
     * method 10 (hybrid score, no continuity correction).
     */
    @ParameterizedTest
    @CsvSource({"56, 70, 48, 80, 0.0524, 0.3339", "9, 10, 3, 10, 0.1705, 0.8090", "5, 56, 0, 29, -0.0381, 0.1926",
            "0, 10, 0, 20, -0.1611, 0.2775", "0, 10, 0, 10, -0.2775, 0.2775", "10, 10, 0, 20, 0.6791, 1.0000",
            "10, 10, 0, 10, 0.6075, 1.0000"})
    void newcombeHybridScoreMatchesNewcombesTable(int x1, int n1, int x2, int n2, double lower, double upper) {
        Stats.Interval ci = Stats.difference(x1, n1, x2, n2, 0.95);
        assertThat(ci.estimate()).isCloseTo((double) x1 / n1 - (double) x2 / n2, within(1e-12));
        assertThat(ci.lower()).isCloseTo(lower, within(0.00005));
        assertThat(ci.upper()).isCloseTo(upper, within(0.00005));
    }

    @Test
    void aRateWithNoTrialsKnowsNothing() {
        assertThat(Stats.wilson(0, 0, 0.95)).isEqualTo(new Stats.Interval(0, 0, 1));
        assertThat(Stats.wilson(10, 10, 0.95).upper()).isEqualTo(1.0);
        assertThatThrownBy(() -> Stats.wilson(1, 2, 0.80)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void passAtKAndPassHatKAtTheirEdges() {
        // k = 1: both are the plain pass rate.
        assertThat(Stats.passAtK(10, 7, 1)).isCloseTo(0.7, within(1e-12));
        assertThat(Stats.passHatK(10, 7, 1)).isCloseTo(0.7, within(1e-12));
        // Never passes / always passes.
        assertThat(Stats.passAtK(10, 0, 5)).isZero();
        assertThat(Stats.passHatK(10, 10, 5)).isEqualTo(1.0);
        assertThat(Stats.passAtK(10, 10, 5)).isEqualTo(1.0);
        // Fewer failures than k: some trial of any k must pass. Fewer passes than k: no k can all pass.
        assertThat(Stats.passAtK(10, 8, 3)).isEqualTo(1.0);
        assertThat(Stats.passHatK(10, 2, 3)).isZero();
        // Against the closed forms: 1 - C(5,3)/C(10,3) = 1 - 10/120; C(5,3)/C(10,3) = 10/120.
        assertThat(Stats.passAtK(10, 5, 3)).isCloseTo(1 - 10.0 / 120, within(1e-12));
        assertThat(Stats.passHatK(10, 5, 3)).isCloseTo(10.0 / 120, within(1e-12));
        assertThatThrownBy(() -> Stats.passAtK(3, 1, 4)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Stats.passHatK(3, 4, 1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void percentilesUseTheNearestRank() {
        List<Long> latencies = List.of(50L, 10L, 40L, 20L, 30L);
        assertThat(Stats.percentile(latencies, 50)).isEqualTo(30);
        assertThat(Stats.percentile(latencies, 95)).isEqualTo(50);
        assertThat(Stats.percentile(List.of(7L), 95)).isEqualTo(7);
        assertThat(Stats.percentile(List.of(), 95)).isZero();
    }
}
