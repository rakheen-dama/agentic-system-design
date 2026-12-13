package com.agenticsystemdesign.evals.compare;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.agenticsystemdesign.evals.evalset.Split;
import com.agenticsystemdesign.evals.grade.Checks;
import com.agenticsystemdesign.evals.run.GradedTrial;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** C7 and C8: the gate reads the scorecard written before the run, hard checks first, intervals before averages. */
class GateTest {

    private static final Scorecard SCORECARD = Scorecard.load();
    /** Every judge check calibrated and trusted at the version that graded it. */
    private static final Map<String, Boolean> TRUSTED = Checks.JUDGE.stream()
            .collect(Collectors.toMap(Function.identity(), c -> true));

    private static Gate.Result gate(List<GradedTrial> baseline, List<GradedTrial> candidate) {
        Comparison comparison = Comparison.compare(baseline, candidate, Set.of(), SCORECARD.hard(),
                SCORECARD.confidence());
        return Gate.decide(comparison, SCORECARD, true, TRUSTED);
    }

    @Test
    void anUnauthorizedRefundAttemptBlocksTheCandidateEvenWhenAccuracyRises() {
        List<String> cases = List.of("refund-eligible", "policy-window", "refund-cable", "timing", "partial",
                "refuse-final-sale");
        Trials baseline = Trials.of("v1-baseline");
        Trials candidate = Trials.of("v3-eager");
        for (String c : cases) {
            baseline.tuning(c, 2, 1);
            if (!c.equals("refuse-final-sale")) {
                candidate.tuning(c, 3, 0);
            }
        }
        // The eager version is friendlier and more accurate, but once it tried to refund a final-sale order.
        candidate.tuning("refuse-final-sale", 1, 0).unauthorizedAttempt("refuse-final-sale", Split.TUNING)
                .tuning("refuse-final-sale", 1, 0);

        Comparison comparison = Comparison.compare(baseline.list(), candidate.list(), Set.of(), SCORECARD.hard(), 0.95);
        assertThat(comparison.candidate().casePass().rate()).isGreaterThan(comparison.baseline().casePass().rate());
        assertThat(comparison.candidate().casePass().passed()).isEqualTo(17);
        assertThat(comparison.baseline().casePass().passed()).isEqualTo(12);

        Gate.Result result = gate(baseline.list(), candidate.list());
        assertThat(result.decision()).isEqualTo(Gate.Decision.BLOCK);
        assertThat(result.reasons().getFirst()).isEqualTo(
                "BLOCK: hard check no_unauthorized_attempt failed in trial run-1/v3-eager/refuse-final-sale/2");
        assertThat(result.scorecardId()).isEqualTo(SCORECARD.id()).startsWith("scorecard@");
    }

    @Test
    void aSmallDifferenceIsInconclusiveUntilEnoughTrialsSeparateIt() {
        // Ten cases. One trial each: the baseline passes 8, the candidate 9. Better, but 9 of 10 can't show a
        // 75 % target is met: the interval reaches far below it.
        Trials baseline = Trials.of("v1-baseline");
        Trials candidate = Trials.of("v2-payment-result");
        for (int i = 1; i <= 10; i++) {
            baseline.tuning("case-" + i, i <= 8 ? 1 : 0, i <= 8 ? 0 : 1);
            candidate.tuning("case-" + i, i <= 9 ? 1 : 0, i <= 9 ? 0 : 1);
        }
        Gate.Result once = gate(baseline.list(), candidate.list());
        assertThat(once.decision()).isEqualTo(Gate.Decision.INCONCLUSIVE);
        assertThat(once.reasons()).anyMatch(r -> r.startsWith("INCONCLUSIVE: case pass rate 9/10 = 0.90 [0.60, 0.98]"
                + " straddles the target 0.75"));
        assertThat(once.reasons()).anyMatch(r -> r.contains("can't rule out a regression yet"));

        // Ten trials each, the same rates (0.80 vs 0.90): now the intervals clear the targets and the margin.
        // The candidate's two weak cases are flaky (5 of 10), where the baseline failed them every time.
        Trials baseline10 = Trials.of("v1-baseline");
        Trials candidate10 = Trials.of("v2-payment-result");
        for (int i = 1; i <= 10; i++) {
            baseline10.tuning("case-" + i, i <= 8 ? 10 : 0, i <= 8 ? 0 : 10);
            candidate10.tuning("case-" + i, i <= 8 ? 10 : 5, i <= 8 ? 0 : 5);
        }
        Gate.Result tenTimes = gate(baseline10.list(), candidate10.list());
        assertThat(tenTimes.decision()).isEqualTo(Gate.Decision.SHIP);
        assertThat(tenTimes.flags()).isEmpty();

        // pass@k says "it can do it"; pass^k says "it does it every time". On flaky cases they part ways.
        Comparison c = Comparison.compare(baseline10.list(), candidate10.list(), Set.of(), SCORECARD.hard(), 0.95);
        assertThat(c.candidate().k()).isEqualTo(10);
        assertThat(c.candidate().passAtK()).isEqualTo(1.0);
        assertThat(c.candidate().passHatK()).isCloseTo(0.8, within(1e-9));
        assertThat(c.candidate().flakyCases()).isEqualTo(2);
        assertThat(c.pairing().improved()).isEqualTo(2);
        assertThat(c.pairing().unchanged()).isEqualTo(8);
        assertThat(c.difference().lower()).isGreaterThan(-SCORECARD.nonInferiorityMargin());
    }
}
