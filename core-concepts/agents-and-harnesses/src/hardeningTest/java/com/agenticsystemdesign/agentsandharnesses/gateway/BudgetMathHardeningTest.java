package com.agenticsystemdesign.agentsandharnesses.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.agenticsystemdesign.agentsandharnesses.contracts.TraceEvent;
import com.agenticsystemdesign.agentsandharnesses.contracts.Usage;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Hardening, not the lesson: the gateway's money rules on their own. */
class BudgetMathHardeningTest {

    private static TraceEvent row(int attempt, String status, double cost) {
        return new TraceEvent("run", TraceEvent.Kind.MODEL_CALL, "m", 4, attempt, status, Usage.NONE, cost, "");
    }

    @Test
    void attemptsAreTheSmallerOfTheRetryLimitAndWhatTheMoneyCovers() {
        assertThat(BudgetMath.attemptsAllowed(1.0, 0.001, 3)).isEqualTo(3);           // the retry limit
        assertThat(BudgetMath.attemptsAllowed(0.0025, 0.001, 3)).isEqualTo(2);        // the money
        assertThat(BudgetMath.attemptsAllowed(0.003, 0.001, 3)).as("0.003/0.001 = 2.999...").isEqualTo(3);
        assertThat(BudgetMath.attemptsAllowed(0.0009, 0.001, 3)).isZero();            // not one worst case
        assertThat(BudgetMath.attemptsAllowed(-0.01, 0.001, 3)).isZero();             // already over
    }

    @Test
    void earlierAttemptsAreChargedWhatTheyLoggedAndAnUnendedOneForEveryTryItCouldStillMake() {
        double worstCase = 0.001;
        int maxTries = 3;
        var endedWithAThrow = List.of(row(1, CallLog.RETRIED, worstCase), row(1, CallLog.FAILED, worstCase));
        assertThat(BudgetMath.earlierCharges(List.of(), 1, worstCase, maxTries)).isZero();
        assertThat(BudgetMath.earlierCharges(endedWithAThrow, 2, worstCase, maxTries)).isCloseTo(0.002, within(1e-12));

        List<TraceEvent> rows = new java.util.ArrayList<>(endedWithAThrow);
        rows.add(row(2, CallLog.RETRIED, worstCase)); // unended mid-retry: 2 more tries possible
        // attempt 3 left no row at all: 3 tries possible
        rows.add(row(4, CallLog.OK, 0.0002));         // succeeded, then the activity failed
        assertThat(BudgetMath.earlierCharges(rows, 5, worstCase, maxTries))
                .isCloseTo(0.0032 + 0.002 + 0.003, within(1e-12));
    }

    @Test
    void aResetThatStartsAgainAtAttemptOneStillSeesWhatWasSpent() {
        var before = List.of(row(1, CallLog.FAILED, 0.001), row(2, CallLog.OK, 0.0004));

        assertThat(BudgetMath.earlierCharges(before, 1, 0.001, 3)).isCloseTo(0.0014, within(1e-12));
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
