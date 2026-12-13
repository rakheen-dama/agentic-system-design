package com.agenticsystemdesign.evals.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.agenticsystemdesign.evals.AgentProperties;
import com.agenticsystemdesign.evals.EvalsTest;
import com.agenticsystemdesign.evals.ScriptedSupport;
import com.agenticsystemdesign.evals.evalset.CaseSeeder;
import com.agenticsystemdesign.evals.gateway.ModelException;
import com.agenticsystemdesign.evals.gateway.ModelRegistry;
import com.agenticsystemdesign.evals.gateway.ScriptedModel;
import com.agenticsystemdesign.evals.shop.ShopSeeder;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * A model outage is not a result. A trial whose model stayed unavailable through every retry, or a judge vote that
 * couldn't be cast, is never recorded: the run pauses (RUNNING or GRADING, with the reason), gives back the
 * reservation, and a resume finishes it with exactly one row per key.
 */
@EvalsTest
@AutoConfigureMockMvc
class OutagePauseHardeningTest {

    @Autowired
    EvalRunner runner;

    @Autowired
    Runs runs;

    @Autowired
    ShopSeeder shop;

    @Autowired
    CaseSeeder evalSet;

    @Autowired
    ModelRegistry registry;

    @Autowired
    AgentProperties props;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    MockMvc mvc;

    @BeforeEach
    void seed() {
        shop.seed();
        evalSet.seed();
    }

    @Test
    void aTrialWhoseModelIsUnavailablePausesTheRunAndResumeRecordsItOnce() {
        ScriptedModel agent = ScriptedSupport.agent(registry).model();
        // which-headphones needs one call (a clarifying question): trial 1 answers, trial 2 meets the outage.
        agent.enqueueReply("Which order do you mean? Please give me its order number (it starts with T-).");
        down(agent);

        EvalRun run = runner.start(new RunSpec("outage", List.of("v1-baseline"), 2, List.of("which-headphones"),
                false, 1.0));
        EvalRun paused = awaitPaused(run.runId());
        assertThat(paused.status()).isEqualTo(EvalRun.Status.RUNNING);
        TrialKey second = TrialPlan.of(run).keys().get(1);
        assertThat(paused.pausedReason()).startsWith("paused: trial " + second.gatewayRunId()
                + ": the agent's model was unavailable");
        assertThat(runs.recordedTrials(run.runId())).as("no row for the trial that met the outage")
                .containsExactly(TrialPlan.of(run).keys().getFirst());
        assertThat(paused.spentUsd()).as("its reservation given back: the 503s billed nothing")
                .isEqualTo(recordedCost(run.runId()));

        runner.resume(run.runId());
        EvalRun done = RunAwait.finished(runs, run.runId());
        assertThat(done.status()).isEqualTo(EvalRun.Status.COMPLETE);
        assertThat(done.pausedReason()).isNull();
        assertThat(runs.recordedTrials(run.runId())).isEqualTo(new HashSet<>(TrialPlan.of(run).keys()));
        assertThat(jdbc.sql("select count(*) from trials where run_id = ? and outcome = 'MODEL_UNAVAILABLE'")
                .param(run.runId()).query(Integer.class).single()).isZero();
    }

    @Test
    void aVoteTheJudgeCannotCastPausesGradingAndTheResumeEndpointFinishesIt() throws Exception {
        ScriptedSupport.agent(registry);
        ScriptedModel judge = ScriptedSupport.judgeFromEvidence(registry);
        down(judge);

        EvalRun run = runner.start(new RunSpec("judge outage", List.of("v1-baseline"), 1, List.of("final-sale"),
                true, 1.0));
        EvalRun paused = awaitPaused(run.runId());
        assertThat(paused.status()).isEqualTo(EvalRun.Status.GRADING);
        assertThat(paused.pausedReason()).startsWith("paused: vote 1 of trial ")
                .contains("the judge's model was unavailable");
        assertThat(votes(run.runId())).as("no vote recorded for the outage").isZero();
        assertThat(paused.spentUsd()).isEqualTo(recordedCost(run.runId()));

        mvc.perform(post("/evals/runs/{id}/resume", run.runId())).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.pausedReason").value(startsWith("paused: vote 1")));
        EvalRun done = RunAwait.finished(runs, run.runId());
        assertThat(done.status()).isEqualTo(EvalRun.Status.COMPLETE);
        assertThat(votes(run.runId())).isEqualTo(run.judge().votes());
        assertThat(runs.progress(done)).isEqualTo(new Runs.Progress(1, 1, 3, 3, 1));

        mvc.perform(post("/evals/runs/{id}/resume", run.runId())).andExpect(status().isConflict());
        mvc.perform(post("/evals/runs/{id}/resume", "run-missing")).andExpect(status().isNotFound());
    }

    /** The next call fails with 503 on every attempt the gateway makes: retries exhausted, an outage. */
    private void down(ScriptedModel model) {
        for (int i = 0; i < props.retry().maxAttempts(); i++) {
            model.enqueueFailure(ModelException.forStatus(503, "Ollama returned 503: model is loading"));
        }
    }

    private EvalRun awaitPaused(String runId) {
        await().atMost(Duration.ofSeconds(30)).until(() -> runs.load(runId).orElseThrow().pausedReason() != null);
        return runs.load(runId).orElseThrow();
    }

    private double recordedCost(String runId) {
        return jdbc.sql("""
                        select coalesce(sum(cost_usd), 0)::float8
                               + coalesce((select sum(cost_usd) from judge_votes where run_id = ?), 0)::float8
                        from trials where run_id = ?""")
                .params(runId, runId).query(Double.class).single();
    }

    private int votes(String runId) {
        return jdbc.sql("select count(*) from judge_votes where run_id = ?").param(runId).query(Integer.class)
                .single();
    }
}
