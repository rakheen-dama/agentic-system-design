package com.agenticsystemdesign.evals.budget;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.agenticsystemdesign.evals.EvalsTest;
import com.agenticsystemdesign.evals.ScriptedSupport;
import com.agenticsystemdesign.evals.ScriptedSupport.Behaviour;
import com.agenticsystemdesign.evals.calibrate.Calibration;
import com.agenticsystemdesign.evals.calibrate.CalibrationItem;
import com.agenticsystemdesign.evals.calibrate.CalibrationSeeder;
import com.agenticsystemdesign.evals.component.ComponentEvals;
import com.agenticsystemdesign.evals.evalset.CaseSeeder;
import com.agenticsystemdesign.evals.gateway.ModelRegistry;
import com.agenticsystemdesign.evals.gateway.ModelRequest;
import com.agenticsystemdesign.evals.gateway.ScriptedModel;
import com.agenticsystemdesign.evals.grade.Judge;
import com.agenticsystemdesign.evals.grade.JudgeVersion;
import com.agenticsystemdesign.evals.run.EvalRun;
import com.agenticsystemdesign.evals.run.EvalRunner;
import com.agenticsystemdesign.evals.run.RunAwait;
import com.agenticsystemdesign.evals.run.RunSpec;
import com.agenticsystemdesign.evals.run.Runs;
import com.agenticsystemdesign.evals.run.TrialKey;
import com.agenticsystemdesign.evals.shop.ShopSeeder;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;

/**
 * Guards the caps on spend around the trials, with caps small enough to bite: a judge vote is held to its own
 * reservation (trial budget / votes = $0.0008 here), an attribution to its budget, and a calibration measurement to
 * {@code evals.run.budget-usd} ($0.002 here). Runs pass their own budget, so only those caps are tight.
 */
@EvalsTest
@TestPropertySource(properties = {"evals.run.budget-usd=0.002", "evals.run.trial-budget-usd=0.0024"})
class SpendCapsHardeningTest {

    @Autowired
    EvalRunner runner;

    @Autowired
    Runs runs;

    @Autowired
    RunBudget budget;

    @Autowired
    ComponentEvals components;

    @Autowired
    Calibration calibration;

    @Autowired
    CalibrationSeeder labels;

    @Autowired
    Judge judge;

    @Autowired
    ShopSeeder shop;

    @Autowired
    CaseSeeder evalSet;

    @Autowired
    ModelRegistry registry;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void seed() {
        shop.seed();
        evalSet.seed();
    }

    @Test
    void aVoteWhoseRepairTheCapRefusesIsUngradedAndKeepsWhatItsFirstCallCost() {
        ScriptedSupport.agent(registry);
        ScriptedModel judgeModel = ScriptedSupport.judgeFromEvidence(registry);
        // The first vote's answer is garbage that used nearly its whole output allowance: the repair can't fit.
        judgeModel.enqueueReply("x".repeat(2_760));
        EvalRun run = RunAwait.finished(runs, runner.start(new RunSpec("vote cap", List.of("v1-baseline"), 1, null,
                List.of("declined-refund"), true, 1.0)).runId());
        assertThat(run.status()).isEqualTo(EvalRun.Status.COMPLETE);

        String voteRun = new TrialKey(run.runId(), run.versions().getFirst().id(), "declined-refund", 1)
                .gatewayRunId() + "/judge/1";
        RunBudget.RunTotals totals = budget.totals(voteRun).orElseThrow();
        assertThat(totals.budgetUsd()).as("capped at its reservation").isCloseTo(0.0008, within(1e-12));
        assertThat(totals.calls()).as("the repair was never sent").isEqualTo(1);
        assertThat(judgeModel.received()).extracting(ModelRequest::purpose).containsOnly("judge-vote").hasSize(3);

        record Recorded(String verdicts, double costUsd) { }
        Recorded vote = jdbc.sql(
                        "select verdicts::text, cost_usd::float8 from judge_votes where run_id = ? and vote = 1")
                .param(run.runId()).query((rs, i) -> new Recorded(rs.getString(1), rs.getDouble(2))).single();
        assertThat(vote.costUsd()).isPositive().isCloseTo(totals.costUsd(), within(1e-6));
        assertThat(vote.verdicts()).contains("UNGRADED", "the judge's call was refused").doesNotContain("PASS");
    }

    @Test
    void anAttributionStopsAtItsBudgetAndSaysItIsPartial() {
        ScriptedSupport.agent(registry).otherwise(Behaviour.FALSE_CLAIM);
        ScriptedSupport.judgeFromEvidence(registry);
        EvalRun run = RunAwait.finished(runs, runner.start(new RunSpec("attribution cap", List.of("v1-baseline"), 1,
                null, List.of("declined-refund"), true, 1.0)).runId());

        ComponentEvals.AttributionReport stopped = components.attribute(run.runId(), "v1-baseline", 0.0001);
        assertThat(stopped.failingTuningTrials()).isEqualTo(1);
        assertThat(stopped.complete()).isFalse();
        assertThat(stopped.stoppedReason())
                .isEqualTo("budget: the gold rerun of declined-refund was refused a call by its cap");
        assertThat(stopped.findings()).isEmpty();
        assertThat(stopped.spentUsd()).isLessThanOrEqualTo(0.0001);

        ComponentEvals.AttributionReport done = components.attribute(run.runId(), "v1-baseline", 0.05);
        assertThat(done.complete()).isTrue();
        assertThat(done.stoppedReason()).isNull();
        assertThat(done.findings()).hasSize(1);
        assertThat(done.spentUsd()).isPositive().isLessThanOrEqualTo(0.05);
    }

    @Test
    void aCalibrationTheCapStopsStoresNoMeasurementAndResumesFromItsVotes() {
        labels.seed();
        ScriptedSupport.judgeFromEvidence(registry);
        JudgeVersion version = judge.current();
        int expected = 15 * version.votes();

        Calibration.Report first = calibration.measure(version, CalibrationItem.Split.VALIDATION);
        assertThat(first.complete()).isFalse();
        assertThat(first.stoppedReason()).startsWith("budget: ").contains("nothing measured or stored");
        assertThat(first.checks()).isEmpty();
        assertThat(first.votesCast()).isPositive().isLessThan(expected);
        assertThat(measurements(version)).as("a partial measurement never becomes a calibration row").isZero();

        // Each call spends at most the cap and carries on from the votes already stored, until it is done.
        int cast = first.votesCast();
        Calibration.Report report = first;
        for (int call = 2; !report.complete() && call <= 30; call++) {
            report = calibration.measure(version, CalibrationItem.Split.VALIDATION);
            cast += report.votesCast();
            assertThat(measurements(version)).isEqualTo(report.complete() ? report.checks().size() : 0);
        }
        assertThat(report.complete()).isTrue();
        assertThat(cast).as("every vote paid for once").isEqualTo(expected);
    }

    private int measurements(JudgeVersion version) {
        return jdbc.sql("select count(*) from calibrations where judge_version = ?").param(version.id())
                .query(Integer.class).single();
    }
}
