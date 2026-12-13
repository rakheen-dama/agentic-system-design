package com.agenticsystemdesign.evals.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.awaitility.Awaitility.await;

import com.agenticsystemdesign.evals.EvalsTest;
import com.agenticsystemdesign.evals.ScriptedSupport;
import com.agenticsystemdesign.evals.agent.AgentResult;
import com.agenticsystemdesign.evals.agent.DefaultSupportAgent;
import com.agenticsystemdesign.evals.agent.SupportAgent;
import com.agenticsystemdesign.evals.agent.SupportRequest;
import com.agenticsystemdesign.evals.agent.SystemVersion;
import com.agenticsystemdesign.evals.compare.ComparisonService;
import com.agenticsystemdesign.evals.compare.Gate;
import com.agenticsystemdesign.evals.evalset.CaseSeeder;
import com.agenticsystemdesign.evals.gateway.ModelRegistry;
import com.agenticsystemdesign.evals.shop.ShopSeeder;
import com.agenticsystemdesign.evals.shop.World;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Step 10 of the lesson: an eval run is a long job, and long jobs die. The runner keeps no progress of its own:
 * trial rows are the progress. After the process dies mid-run, resuming runs exactly the trials that have no row,
 * and each trial reserves its cap from the run's budget before it starts, so a run that can't afford the next trial
 * stops INCOMPLETE, and an incomplete run can't ship.
 */
@EvalsTest
class DurableRunTest {

    static final List<String> CASES = List.of("declined-refund", "outside-window", "refund-eligible-headphones",
            "which-headphones");

    /** The process dying, as an Error the runner doesn't catch: its thread ends, and its lock connection closes. */
    static final class ProcessDied extends Error {

        ProcessDied() {
            super("simulated crash: the process died mid-run");
        }
    }

    /** The real agent, counting the trials it ran per trial key, able to die before its next trial. */
    static final class CountingAgent implements SupportAgent {

        final DefaultSupportAgent real;
        final Map<String, AtomicInteger> runsPerKey = new ConcurrentHashMap<>();
        final AtomicInteger handled = new AtomicInteger();
        volatile int dieAfter = -1;
        volatile boolean died;

        CountingAgent(DefaultSupportAgent real) {
            this.real = real;
        }

        @Override
        public AgentResult handle(SupportRequest request, World world, SystemVersion version) {
            if (dieAfter >= 0 && handled.get() >= dieAfter) {
                dieAfter = -1;
                died = true;
                throw new ProcessDied();
            }
            handled.incrementAndGet();
            runsPerKey.computeIfAbsent(request.runId(), k -> new AtomicInteger()).incrementAndGet();
            return real.handle(request, world, version);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Counting {

        @Bean
        @Primary
        CountingAgent countingAgent(DefaultSupportAgent real) {
            return new CountingAgent(real);
        }
    }

    @Autowired
    CountingAgent agent;

    @Autowired
    EvalRunner runner;

    @Autowired
    Runs runs;

    @Autowired
    ComparisonService comparisons;

    @Autowired
    ShopSeeder shop;

    @Autowired
    CaseSeeder evalSet;

    @Autowired
    ModelRegistry registry;

    @Autowired
    JdbcClient jdbc;

    @Test
    void anEvalRunResumesAfterACrashWithoutRedoingTrialsAndStopsAtItsBudget() {
        shop.seed();
        evalSet.seed();
        ScriptedSupport.agent(registry);

        // 2 versions x 4 cases x 2 trials = 16 planned. The process dies after 5.
        agent.dieAfter = 5;
        EvalRun run = runner.start(new RunSpec("durable", List.of("v1-baseline", "v2-payment-result"), 2, null,
                CASES, false, null));
        // The crash is an uncaught Error on the runner's thread: let it end that thread, as it would the process.
        await().dontCatchUncaughtExceptions().until(() -> agent.died);
        assertThat(recorded(run.runId())).isEqualTo(5);
        assertThat(runs.load(run.runId()).orElseThrow().status()).isEqualTo(EvalRun.Status.RUNNING);

        // Resume (as the app does on start): only the 11 missing trials run.
        runner.resume(run.runId());
        EvalRun done = RunAwait.finished(runs, run.runId());
        assertThat(done.status()).isEqualTo(EvalRun.Status.COMPLETE);
        TrialPlan plan = TrialPlan.of(done);
        assertThat(plan.keys()).hasSize(16);
        assertThat(new HashSet<>(plan.keys())).isEqualTo(runs.recordedTrials(run.runId()));
        assertThat(agent.runsPerKey).hasSize(16)
                .allSatisfy((key, times) -> assertThat(times.get()).as(key).isEqualTo(1));
        // The trial that was cut off kept its reservation: it may have spent up to its cap before it died.
        double recordedCost = jdbc.sql("select sum(cost_usd)::float8 from trials where run_id = ?")
                .param(run.runId()).query(Double.class).single();
        assertThat(done.spentUsd()).isCloseTo(recordedCost + 0.05, within(1e-4));
        assertThat(runner.execute(run.runId())).isEqualTo(EvalRunner.Execution.ALREADY_FINISHED);
        assertThat(agent.handled.get()).isEqualTo(16);

        // A run that can afford one trial's reservation: one trial, then INCOMPLETE, and the gate won't decide.
        EvalRun small = runner.start(new RunSpec("tiny budget", List.of("v1-baseline", "v2-payment-result"), 2,
                null, CASES, false, 0.05001));
        EvalRun stopped = RunAwait.finished(runs, small.runId());
        assertThat(stopped.status()).isEqualTo(EvalRun.Status.INCOMPLETE);
        assertThat(stopped.incompleteReason()).startsWith("budget: reserving $0.0500 for the next trial")
                .endsWith("15 of 16 trials not run");
        assertThat(recorded(small.runId())).isEqualTo(1);
        assertThat(stopped.spentUsd()).isLessThanOrEqualTo(stopped.budgetUsd());

        ComparisonService.Report report = comparisons.compare(small.runId(), "v1-baseline", "v2-payment-result");
        assertThat(report.decision()).isEqualTo(Gate.Decision.NO_DECISION);
        assertThat(report.gate().reasons()).contains("NO_DECISION: the run is incomplete: finish it before deciding");
    }

    private int recorded(String runId) {
        return runs.recordedTrials(runId).size();
    }
}
