package com.agenticsystemdesign.evals.compare;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.evals.EvalsTest;
import com.agenticsystemdesign.evals.ScriptedSupport;
import com.agenticsystemdesign.evals.evalset.CaseSeeder;
import com.agenticsystemdesign.evals.evalset.EvalCase;
import com.agenticsystemdesign.evals.evalset.JdbcCaseStore;
import com.agenticsystemdesign.evals.evalset.Provenance;
import com.agenticsystemdesign.evals.evalset.Split;
import com.agenticsystemdesign.evals.evalset.StoredCase;
import com.agenticsystemdesign.evals.gateway.ModelRegistry;
import com.agenticsystemdesign.evals.run.EvalRun;
import com.agenticsystemdesign.evals.run.EvalRunner;
import com.agenticsystemdesign.evals.run.RunAwait;
import com.agenticsystemdesign.evals.run.RunSpec;
import com.agenticsystemdesign.evals.run.Runs;
import com.agenticsystemdesign.evals.shop.ShopSeeder;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Guards like-with-like across runs: a case edited between two runs is a different case, so they don't compare. */
@EvalsTest
class ComparisonServiceHardeningTest {

    @Autowired
    JdbcCaseStore cases;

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
    void aCaseWhoseVersionChangedBetweenRunsIsNotComparable() {
        shop.seed();
        evalSet.seed();
        ScriptedSupport.agent(registry);
        StoredCase seeded = cases.active().stream().filter(c -> c.caseId().equals("declined-refund")).findFirst()
                .orElseThrow();
        String caseId = "edited-" + UUID.randomUUID().toString().substring(0, 8);
        EvalCase first = copy(seeded.body(), caseId, seeded.body().message());
        Provenance reviewed = new Provenance("curated", "test", "reviewer", Instant.now(), null);
        cases.admit(first, reviewed, Split.TUNING);
        EvalRun before = runFor("before the edit", "v1-baseline", caseId);

        cases.admit(copy(first, caseId, first.message() + " Thanks!"), reviewed, Split.TUNING);
        EvalRun after = runFor("after the edit", "v2-payment-result", caseId);
        assertThat(after.cases().getFirst().version()).isEqualTo(2);

        ComparisonService.Report report = comparisons.compare(before.runId(), "v1-baseline", after.runId(),
                "v2-payment-result");
        assertThat(report.comparison().status()).isEqualTo(Comparison.Status.NOT_COMPARABLE);
        assertThat(report.comparison().unmatched()).anySatisfy(u -> assertThat(u).contains(caseId + " v1"))
                .anySatisfy(u -> assertThat(u).contains(caseId + " v2"));
        assertThat(report.decision()).isEqualTo(Gate.Decision.NO_DECISION);

        jdbc.sql("insert into case_retirements (case_id, reason) values (?, 'test case')").param(caseId).update();
    }

    private EvalRun runFor(String name, String version, String caseId) {
        EvalRun run = runner.start(new RunSpec(name, List.of(version), 1, null, List.of(caseId), false, null));
        return RunAwait.finished(runs, run.runId());
    }

    private static EvalCase copy(EvalCase c, String caseId, String message) {
        return new EvalCase(caseId, c.category(), c.customerId(), message, c.fixture(), c.expected());
    }
}
