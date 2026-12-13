package com.agenticsystemdesign.agentsandharnesses.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Hardening, not the lesson: the gateway's money rules on their own. */
class BudgetMathHardeningTest {

    @Test
    void attemptsAreTheSmallerOfTheRetryLimitAndWhatTheMoneyCovers() {
        assertThat(BudgetMath.attemptsAllowed(1.0, 0.001, 3)).isEqualTo(3);           // the retry limit
        assertThat(BudgetMath.attemptsAllowed(0.0025, 0.001, 3)).isEqualTo(2);        // the money
        assertThat(BudgetMath.attemptsAllowed(0.003, 0.001, 3)).as("0.003/0.001 = 2.999...").isEqualTo(3);
        assertThat(BudgetMath.attemptsAllowed(0.0009, 0.001, 3)).isZero();            // not one worst case
        assertThat(BudgetMath.attemptsAllowed(-0.01, 0.001, 3)).isZero();             // already over
    }

    @Test
    void theEstimateUsesTheDensestRecentRatio() {
        var estimator = new TokenEstimator();
        assertThat(estimator.estimate(1000)).as("uncalibrated: the raw rule + 10%").isEqualTo(1100);

        estimator.calibrate(1000, 900);  // dense code
        estimator.calibrate(1000, 600);  // prose: a lower ratio must not shrink the next reservation
        assertThat(estimator.estimate(1000)).isBetween(990, 991); // ceil of 1000 x 0.9 x 1.1

        for (int i = 0; i < TokenEstimator.WINDOW; i++) {
            estimator.calibrate(1000, 600);
        }
        assertThat(estimator.estimate(1000)).as("the dense call has left the window").isBetween(660, 661);
    }

    @Test
    void backoffDoublesUpToItsCap() {
        assertThat(BudgetMath.backoffMillis(1, 500, 8000)).isEqualTo(500);
        assertThat(BudgetMath.backoffMillis(2, 500, 8000)).isEqualTo(1000);
        assertThat(BudgetMath.backoffMillis(5, 500, 8000)).isEqualTo(8000);
        assertThat(BudgetMath.backoffMillis(60, 500, 8000)).isEqualTo(8000);
    }
}
