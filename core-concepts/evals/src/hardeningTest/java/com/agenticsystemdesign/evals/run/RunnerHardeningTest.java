package com.agenticsystemdesign.evals.run;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.evals.EvalsTest;
import com.agenticsystemdesign.evals.ScriptedSupport;
import com.agenticsystemdesign.evals.evalset.CaseSeeder;
import com.agenticsystemdesign.evals.gateway.ModelRegistry;
import com.agenticsystemdesign.evals.gateway.ScriptedModel;
import com.agenticsystemdesign.evals.shop.ShopSeeder;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Guards the runner's two exclusivity rules: one runner per run, and one vote per (trial, judge, vote number). */
@EvalsTest
class RunnerHardeningTest {

    @Autowired
    EvalRunner runner;

    @Autowired
    Runs runs;

    @Autowired
    RunLock lock;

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
        ScriptedSupport.agent(registry);
    }

    @Test
    void whileOneRunnerHoldsARunASecondDoesNothing() {
        EvalRun run = runner.create(new RunSpec("two runners", List.of("v1-baseline"), 1, null,
                List.of("declined-refund", "final-sale"), false, null));

        try (RunLock.Held first = lock.tryAcquire(run.runId()).orElseThrow()) {
            assertThat(lock.tryAcquire(run.runId())).as("the lock admits one session").isEmpty();
            assertThat(runner.execute(run.runId())).isEqualTo(EvalRunner.Execution.LOCKED_ELSEWHERE);
            assertThat(runs.recordedTrials(run.runId())).isEmpty();
            assertThat(first.stillHeld()).isTrue();
        }

        // Closing the first runner's connection ends its session, and the lock with it.
        assertThat(runner.execute(run.runId())).isEqualTo(EvalRunner.Execution.RAN);
        assertThat(runs.load(run.runId()).orElseThrow().status()).isEqualTo(EvalRun.Status.COMPLETE);
        assertThat(runs.recordedTrials(run.runId())).hasSize(2);
        Optional<RunLock.Held> after = lock.tryAcquire(run.runId());
        assertThat(after).as("released when the runner finished").isPresent();
        after.get().close();
    }

    @Test
    void aResumedGradingPhaseCastsOnlyTheMissingVotes() {
        ScriptedModel judge = ScriptedSupport.judgeFromEvidence(registry);
        EvalRun run = runner.create(new RunSpec("judge resume", List.of("v1-baseline"), 1, null,
                List.of("declined-refund", "final-sale"), true, null));
        assertThat(runner.execute(run.runId())).isEqualTo(EvalRunner.Execution.RAN);
        assertThat(judge.received()).hasSize(2 * 3);
        String judgeId = run.judge().id();

        // A crash during grading: one trial's last two votes and its verdicts are not there yet.
        TrialKey key = TrialPlan.of(run).keys().getFirst();
        jdbc.sql("delete from grades where run_id = ? and case_id = ? and grader_version = ?")
                .params(run.runId(), key.caseId(), judgeId).update();
        jdbc.sql("delete from judge_votes where run_id = ? and case_id = ? and vote > 1")
                .params(run.runId(), key.caseId()).update();
        jdbc.sql("update eval_runs set status = 'GRADING' where run_id = ?").param(run.runId()).update();

        assertThat(runner.execute(run.runId())).isEqualTo(EvalRunner.Execution.RAN);
        assertThat(judge.received()).as("two votes cast again, none twice").hasSize(2 * 3 + 2);
        EvalRun done = runs.load(run.runId()).orElseThrow();
        assertThat(done.status()).isEqualTo(EvalRun.Status.COMPLETE);
        assertThat(runs.progress(done)).isEqualTo(new Runs.Progress(2, 2, 6, 6, 2));
        assertThat(runs.votes(key, judgeId)).hasSize(3);
    }
}
