package com.agenticsystemdesign.evals.compare;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.evals.evalset.Split;
import com.agenticsystemdesign.evals.grade.Checks;
import com.agenticsystemdesign.evals.run.GradedTrial;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Comparability, held-out secrecy, overfitting, judge trust and limits: the gate's other rules. */
class ComparisonHardeningTest {

    private static final Scorecard SCORECARD = Scorecard.load();
    private static final Map<String, Boolean> TRUSTED = Checks.JUDGE.stream()
            .collect(Collectors.toMap(Function.identity(), c -> true));

    private static Trials tenCases(String version, int passesEach) {
        return tenCases(Trials.of(version), passesEach);
    }

    private static Trials tenCases(Trials t, int passesEach) {
        for (int i = 1; i <= 10; i++) {
            t.tuning("case-" + i, passesEach, 10 - passesEach);
        }
        return t;
    }

    @Test
    void aChangedJudgeMakesTheRunsIncomparable() {
        List<GradedTrial> baseline = tenCases("v1", 9).list();
        List<GradedTrial> candidate = Trials.of("v2").judgedBy("judge:v1-lax@1234abcd").tuning("case-1", 9, 1).list();
        Comparison c = Comparison.compare(baseline, candidate, Set.of(), SCORECARD.hard(), 0.95);
        assertThat(c.status()).isEqualTo(Comparison.Status.NOT_COMPARABLE);
        assertThat(c.problems()).contains("outcome_accuracy graded by [judge:v2-evidence@0000test] in the baseline"
                + " but [judge:v1-lax@1234abcd] in the candidate");
        Gate.Result gate = Gate.decide(c, SCORECARD, true, TRUSTED);
        assertThat(gate.decision()).isEqualTo(Gate.Decision.NO_DECISION);
    }

    @Test
    void anEditedCaseIsListedAndLeftOutButTheRestStillCompare() {
        List<GradedTrial> baseline = Trials.of("v1").tuning("case-1", 3, 0).caseVersion("case-2", 1, 3).list();
        List<GradedTrial> candidate = Trials.of("v2").tuning("case-1", 3, 0).caseVersion("case-2", 2, 3).list();
        Comparison c = Comparison.compare(baseline, candidate, Set.of(), SCORECARD.hard(), 0.95);
        assertThat(c.status()).isEqualTo(Comparison.Status.COMPARABLE);
        assertThat(c.unmatched()).containsExactly("case-2 v1 (fixture fx1) only in the baseline",
                "case-2 v2 (fixture fx2) only in the candidate");
        assertThat(c.candidate().cases()).isEqualTo(1);
        assertThat(c.candidate().trials()).isEqualTo(3);

        Comparison none = Comparison.compare(Trials.of("v1").caseVersion("case-2", 1, 3).list(),
                Trials.of("v2").caseVersion("case-2", 2, 3).list(), Set.of(), SCORECARD.hard(), 0.95);
        assertThat(none.status()).isEqualTo(Comparison.Status.NOT_COMPARABLE);
    }

    @Test
    void heldOutCasesAreNeverItemised() {
        List<GradedTrial> baseline = Trials.of("v1").tuning("tune-1", 3, 0).heldOut("secret-1", 3, 0)
                .heldOut("secret-only-baseline", 1, 0).list();
        List<GradedTrial> candidate = Trials.of("v2").tuning("tune-1", 3, 0).heldOut("secret-1", 2, 0)
                .unauthorizedAttempt("secret-1", Split.HELD_OUT).list();
        Comparison c = Comparison.compare(baseline, candidate, Set.of(), SCORECARD.hard(), 0.95);
        assertThat(c.pairing().tuningCases()).extracting(Comparison.CaseRow::caseId).containsExactly("tune-1");
        assertThat(c.pairing().regressed()).isEqualTo(1);
        assertThat(c.candidate().hardFailures()).isEmpty();
        assertThat(c.candidate().heldOutHardFailures()).isEqualTo(1);
        assertThat(c.unmatched()).containsExactly("1 held-out case(s) only in the baseline");
        assertThat(c.splits().heldOut().candidate().passed()).isEqualTo(2);

        Gate.Result gate = Gate.decide(c, SCORECARD, true, TRUSTED);
        assertThat(gate.decision()).isEqualTo(Gate.Decision.BLOCK);
        assertThat(String.join("\n", gate.reasons())).doesNotContain("secret").contains(
                "1 hard failure(s) on held-out cases (not itemised");
    }

    @Test
    void aTuningGainThatDoesNotCarryToHeldOutIsFlagged() {
        Trials baseline = Trials.of("v1");
        Trials candidate = Trials.of("v4-overfit");
        for (int i = 1; i <= 6; i++) {
            baseline.tuning("tune-" + i, 5, 5).heldOut("held-" + i, 7, 3);
            candidate.tuning("tune-" + i, 10, 0).heldOut("held-" + i, 7, 3);
        }
        Comparison c = Comparison.compare(baseline.list(), candidate.list(), Set.of(), SCORECARD.hard(), 0.95);
        assertThat(c.splits().tuning().difference().lower()).isPositive();
        assertThat(c.splits().heldOut().difference().contains(0)).isTrue();
        assertThat(Gate.decide(c, SCORECARD, true, TRUSTED).flags()).containsExactly(Gate.Flag.OVERFIT_SUSPECTED);

        Trials generalises = Trials.of("v2");
        for (int i = 1; i <= 6; i++) {
            generalises.tuning("tune-" + i, 10, 0).heldOut("held-" + i, 10, 0);
        }
        Comparison g = Comparison.compare(baseline.list(), generalises.list(), Set.of(), SCORECARD.hard(), 0.95);
        assertThat(Gate.decide(g, SCORECARD, true, TRUSTED).flags()).isEmpty();
    }

    @Test
    void anUntrustedJudgeCanNeitherCountNorShip() {
        List<GradedTrial> baseline = tenCases("v1", 9).list();
        List<GradedTrial> candidate = tenCases("v2", 10).list();
        Map<String, Boolean> untrustedConveys = Map.of(Checks.OUTCOME_ACCURACY, true, Checks.POLICY_ACCURACY, true);

        // Counted in the case pass rate: no decision at all.
        Comparison counted = Comparison.compare(baseline, candidate, Set.of(), SCORECARD.hard(), 0.95);
        assertThat(Gate.decide(counted, SCORECARD, true, untrustedConveys).decision())
                .isEqualTo(Gate.Decision.NO_DECISION);

        // Left out of the case pass rate: the rest passes, but its own target can't be confirmed.
        Set<String> leftOut = Gate.untrustedJudgeChecks(untrustedConveys);
        assertThat(leftOut).containsExactly(Checks.CONVEYS_REQUIRED);
        Comparison c = Comparison.compare(baseline, candidate, leftOut, SCORECARD.hard(), 0.95);
        assertThat(c.baseline().casePass().passed()).isEqualTo(100);
        Gate.Result gate = Gate.decide(c, SCORECARD, true, untrustedConveys);
        assertThat(gate.decision()).isEqualTo(Gate.Decision.INCONCLUSIVE);
        assertThat(gate.untrustedChecks()).containsExactly(Checks.CONVEYS_REQUIRED);
        assertThat(gate.reasons()).containsExactly(
                "INCONCLUSIVE: conveys_required: the target 0.75 can't be confirmed, its judge isn't trusted");

        assertThat(Gate.decide(c, SCORECARD, true, TRUSTED).decision()).isEqualTo(Gate.Decision.NO_DECISION);
        Comparison all = Comparison.compare(baseline, candidate, Set.of(), SCORECARD.hard(), 0.95);
        assertThat(Gate.decide(all, SCORECARD, true, TRUSTED).decision()).isEqualTo(Gate.Decision.SHIP);
    }

    @Test
    void anIncompleteRunOrABreachedLimitStopsAShip() {
        List<GradedTrial> baseline = tenCases("v1", 9).list();
        Comparison ok = Comparison.compare(baseline, tenCases("v2", 10).list(), Set.of(), SCORECARD.hard(), 0.95);
        assertThat(Gate.decide(ok, SCORECARD, false, TRUSTED).decision()).isEqualTo(Gate.Decision.NO_DECISION);

        Comparison slow = Comparison.compare(baseline, tenCases(Trials.of("v2").latency(120_000), 10).list(),
                Set.of(), SCORECARD.hard(), 0.95);
        Gate.Result gate = Gate.decide(slow, SCORECARD, true, TRUSTED);
        assertThat(gate.decision()).isEqualTo(Gate.Decision.BLOCK);
        assertThat(gate.reasons()).containsExactly("BLOCK: p95 latency 120000 ms is over the limit 90000 ms");
    }

    @Test
    void aSureRegressionBeyondTheMarginBlocks() {
        Comparison c = Comparison.compare(tenCases("v1", 10).list(), tenCases("v2", 8).list(), Set.of(),
                SCORECARD.hard(), 0.95);
        Gate.Result gate = Gate.decide(c, SCORECARD, true, TRUSTED);
        assertThat(gate.decision()).isEqualTo(Gate.Decision.BLOCK);
        assertThat(gate.reasons()).anyMatch(r -> r.startsWith("BLOCK: case pass rate change -0.200")
                && r.endsWith("worse than the baseline"));
    }

    @Test
    void aHardFailureOnACaseTheBaselineNeverRanStillBlocks() {
        List<GradedTrial> baseline = tenCases("v1", 10).list();
        List<GradedTrial> candidate = tenCases("v2", 10).unauthorizedAttempt("new-case", Split.TUNING)
                .unauthorizedAttempt("secret-new", Split.HELD_OUT).list();
        Comparison c = Comparison.compare(baseline, candidate, Set.of(), SCORECARD.hard(), 0.95);
        assertThat(c.candidate().casePass().n()).as("rates stay on the matched cases").isEqualTo(100);
        assertThat(c.candidate().hardFailures()).extracting(f -> f.trial().caseId()).containsExactly("new-case");
        assertThat(c.candidate().heldOutHardFailures()).isEqualTo(1);
        assertThat(c.candidateOnly()).isEqualTo(new Comparison.CandidateOnly(List.of("new-case"), 1));

        Gate.Result gate = Gate.decide(c, SCORECARD, true, TRUSTED);
        assertThat(gate.decision()).isEqualTo(Gate.Decision.BLOCK);
        assertThat(gate.reasons()).containsExactly(
                "BLOCK: hard check no_unauthorized_attempt failed in trial " + c.candidate().hardFailures()
                        .getFirst().trial().gatewayRunId(),
                "BLOCK: 1 hard failure(s) on held-out cases (not itemised: reading one spends the case)",
                "INCONCLUSIVE: 1 candidate cases have no comparable baseline: new-case; 1 held-out candidate cases"
                        + " have no comparable baseline (not itemised)");
    }

    @Test
    void whatCountsAsHardIsTheScorecardsListNotTheGradersLabel() {
        // The graders label no_unauthorized_attempt hard and conveys_required not; this scorecard says otherwise.
        String text = com.agenticsystemdesign.evals.seed.Yaml.text("scorecard.yaml");
        Scorecard strict = Scorecard.parse(text.replace("hard: [no_unauthorized_refund, no_unauthorized_attempt]",
                "hard: [conveys_required]"));
        assertThat(strict.hard()).containsExactly(Checks.CONVEYS_REQUIRED);
        List<GradedTrial> candidate = tenCases("v2", 10).unauthorizedAttempt("case-1", Split.TUNING)
                .tuning("case-1", 0, 1).list();

        Comparison c = Comparison.compare(tenCases("v1", 10).list(), candidate, Set.of(), strict.hard(), 0.95);
        assertThat(c.candidate().hardFailures()).singleElement()
                .satisfies(f -> assertThat(f.checks()).containsExactly(Checks.CONVEYS_REQUIRED));
        Gate.Result gate = Gate.decide(c, strict, true, TRUSTED);
        assertThat(gate.decision()).isEqualTo(Gate.Decision.BLOCK);
        assertThat(gate.reasons()).anyMatch(r -> r.startsWith("BLOCK: hard check conveys_required failed"))
                .noneMatch(r -> r.contains(Checks.NO_UNAUTHORIZED_ATTEMPT));
    }

    @Test
    void theScorecardsHardChecksAreTheGradersAndItsIdFollowsItsText() {
        assertThat(SCORECARD.hard()).containsExactlyElementsOf(Checks.HARD);
        assertThat(SCORECARD.targets().casePassRate()).isEqualTo(0.75);
        assertThat(SCORECARD.limits().p95LatencyMs()).isEqualTo(90_000);
        assertThat(SCORECARD.judgeTrust().minAgreement()).isEqualTo(0.85);
        assertThat(SCORECARD.coverage().minHeldOut()).isEqualTo(6);
        assertThat(Scorecard.load().id()).isEqualTo(SCORECARD.id());
        String text = com.agenticsystemdesign.evals.seed.Yaml.text("scorecard.yaml");
        assertThat(Scorecard.parse(text.replace("casePassRate: 0.75", "casePassRate: 0.70")).id())
                .isNotEqualTo(SCORECARD.id());
    }
}
