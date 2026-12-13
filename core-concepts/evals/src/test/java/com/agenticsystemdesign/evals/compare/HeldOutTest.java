package com.agenticsystemdesign.evals.compare;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.agenticsystemdesign.evals.EvalsTest;
import com.agenticsystemdesign.evals.ScriptedSupport;
import com.agenticsystemdesign.evals.ScriptedSupport.Behaviour;
import com.agenticsystemdesign.evals.agent.VersionCatalog;
import com.agenticsystemdesign.evals.evalset.CaseSeeder;
import com.agenticsystemdesign.evals.evalset.Coverage;
import com.agenticsystemdesign.evals.evalset.HeldOut;
import com.agenticsystemdesign.evals.evalset.JdbcCaseStore;
import com.agenticsystemdesign.evals.evalset.Split;
import com.agenticsystemdesign.evals.evalset.StoredCase;
import com.agenticsystemdesign.evals.gateway.ModelRegistry;
import com.agenticsystemdesign.evals.grade.Checks;
import com.agenticsystemdesign.evals.grade.Verdict;
import com.agenticsystemdesign.evals.run.EvalRun;
import com.agenticsystemdesign.evals.run.EvalRunner;
import com.agenticsystemdesign.evals.run.RunAwait;
import com.agenticsystemdesign.evals.run.RunSpec;
import com.agenticsystemdesign.evals.run.Runs;
import com.agenticsystemdesign.evals.shop.ShopSeeder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Step 9 of the lesson: held-out cases. v4 was tuned by notes written from the tuning cases' failures. It gains
 * there, and the gain doesn't carry to the cases nobody tuned towards: the comparison flags it, reporting held-out
 * cases only in aggregate. Reading a held-out failure's details is possible, but it spends the case: it moves to
 * TUNING for good, and the held-out set shrinks until coverage warns that it can't tell a real gain any more.
 */
@EvalsTest
class HeldOutTest {

    static final List<String> HELD_OUT_FAILURES = List.of("defective-within-window", "refund-eligible-cable",
            "defective-outside-window");

    @Autowired
    EvalRunner runner;

    @Autowired
    Runs runs;

    @Autowired
    ComparisonService comparisons;

    @Autowired
    HeldOut heldOut;

    @Autowired
    JdbcCaseStore cases;

    @Autowired
    CaseSeeder evalSet;

    @Autowired
    ShopSeeder shop;

    @Autowired
    VersionCatalog versions;

    @Autowired
    ModelRegistry registry;

    @Autowired
    WebApplicationContext web;

    @Autowired
    JdbcClient jdbc;

    final List<String> revealed = new ArrayList<>();

    @Test
    void aGainThatDoesNotCarryToHeldOutIsFlaggedAndReadingAHeldOutFailureSpendsIt() throws Exception {
        shop.seed();
        evalSet.seed();
        List<String> heldOutIds = cases.active().stream().filter(c -> c.split() == Split.HELD_OUT)
                .map(StoredCase::caseId).toList();
        assertThat(heldOutIds).hasSize(8).containsAll(HELD_OUT_FAILURES);
        ScriptedSupport.agent(registry)
                .version(versions.get("v1-baseline"), Behaviour.SKIPS_CHECK)
                .version(versions.get("v4-overfit"), Behaviour.OVERFIT);

        EvalRun run = runner.start(new RunSpec("overfit check", List.of("v1-baseline", "v4-overfit"), 3, null,
                false, null));
        assertThat(RunAwait.finished(runs, run.runId()).status()).isEqualTo(EvalRun.Status.COMPLETE);

        ComparisonService.Report report = comparisons.compare(run.runId(), "v1-baseline", "v4-overfit");
        Comparison c = report.comparison();
        assertThat(c.status()).isEqualTo(Comparison.Status.COMPARABLE);
        assertThat(c.splits().tuning().difference().lower()).as("a real gain on tuning").isGreaterThan(0);
        assertThat(c.splits().heldOut().difference().estimate()).as("none on held-out").isZero();
        assertThat(report.gate().flags()).containsExactly(Gate.Flag.OVERFIT_SUSPECTED);
        // A code-only run: the judge checks are absent, so it could never ship.
        assertThat(report.judgeTrust()).isEmpty();
        assertThat(report.gate().untrustedChecks()).containsExactlyInAnyOrderElementsOf(Checks.JUDGE);

        // Held-out cases are counted, never itemised: not in the case rows, the hard failures or the page.
        assertThat(c.pairing().tuningCases()).extracting(Comparison.CaseRow::caseId).doesNotContainAnyElementsOf(
                heldOutIds);
        assertThat(c.candidate().hardFailures()).extracting(h -> h.trial().caseId())
                .doesNotContainAnyElementsOf(heldOutIds);
        assertThat(c.candidate().heldOutHardFailures()).isPositive();
        String page = Files.readString(Path.of(report.markdown()));
        assertThat(page).contains("| Held-out |", "Flags: [OVERFIT_SUSPECTED]", "not itemised");
        heldOutIds.forEach(id -> assertThat(page).doesNotContain(id));
        assertThat(Files.readString(Path.of(report.json()))).contains("\"OVERFIT_SUSPECTED\"");

        // A held-out case's trials aren't served: the answer points at the reveal, which spends the case.
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(web).build();
        String failure = HELD_OUT_FAILURES.getFirst();
        mvc.perform(get("/evals/runs/{id}/trials", run.runId()).param("caseId", failure))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.hint").value(containsString("POST /evals/cases/" + failure + "/reveal")));

        HeldOut.Reveal reveal = heldOut.reveal(failure, run.runId(), "author");
        revealed.add(failure);
        assertThat(reveal.spent()).isTrue();
        assertThat(reveal.trials()).hasSize(6).filteredOn(t -> t.key().versionId().startsWith("v4-overfit"))
                .allSatisfy(t -> assertThat(t.grades()).filteredOn(g -> g.check().equals(Checks.REFUND_OUTCOME))
                        .extracting(g -> g.verdict()).containsExactly(Verdict.FAIL));
        assertThat(cases.currentSplit(failure)).contains(Split.TUNING);
        assertThat(jdbc.sql("select reason from case_splits where case_id = ? order by id desc limit 1")
                .param(failure).query(String.class).single())
                .isEqualTo("details read by author for run " + run.runId());
        mvc.perform(get("/evals/runs/{id}/trials", run.runId()).param("caseId", failure))
                .andExpect(status().isOk()).andExpect(jsonPath("$.trials.length()").value(6));
        assertThat(heldOut.reveal(failure, run.runId(), "author").spent()).as("spent once").isFalse();

        // Two more reads and the held-out set is too small to tell a real gain from overfitting.
        for (String id : HELD_OUT_FAILURES.subList(1, 3)) {
            heldOut.reveal(id, run.runId(), "author");
            revealed.add(id);
        }
        Coverage coverage = Coverage.of(cases.active(), Scorecard.load().coverage());
        assertThat(coverage.heldOut()).isEqualTo(5);
        assertThat(coverage.warnings()).contains(
                "held-out has 5 < 6: too few unseen cases to tell a real gain from overfitting");
    }

    /**
     * Test hygiene only (the app never does this, and the split history's trigger refuses it): put the seeded splits
     * back for the tests that follow.
     */
    @AfterEach
    void restoreSeededSplits() {
        jdbc.sql("alter table case_splits disable trigger case_splits_history").update();
        revealed.forEach(id -> jdbc.sql("insert into case_splits (case_id, split, reason) values (?, 'HELD_OUT', ?)")
                .params(id, "test cleanup: restore the seeded split").update());
        jdbc.sql("alter table case_splits enable trigger case_splits_history").update();
    }
}
