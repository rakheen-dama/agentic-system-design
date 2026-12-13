package com.agenticsystemdesign.evals.evalset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.evals.EvalsTest;
import com.agenticsystemdesign.evals.ScriptedSupport;
import com.agenticsystemdesign.evals.agent.TraceEvent;
import com.agenticsystemdesign.evals.gateway.ModelRegistry;
import com.agenticsystemdesign.evals.grade.CheckResult;
import com.agenticsystemdesign.evals.grade.Checks;
import com.agenticsystemdesign.evals.grade.Verdict;
import com.agenticsystemdesign.evals.run.EvalRun;
import com.agenticsystemdesign.evals.run.EvalRunner;
import com.agenticsystemdesign.evals.run.GradedTrial;
import com.agenticsystemdesign.evals.run.RunAwait;
import com.agenticsystemdesign.evals.run.RunSpec;
import com.agenticsystemdesign.evals.run.Runs;
import com.agenticsystemdesign.evals.run.TrialStore;
import com.agenticsystemdesign.evals.shop.PolicyLibrary;
import com.agenticsystemdesign.evals.shop.ShopSeeder;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Step 2 of the lesson: the eval set. A case is admitted only by a review, which catches the plausible bulk draft
 * whose expected outcome is wrong. An admitted case keeps the world it was written for: its fixture hash pins the
 * policy versions in force on its date, and its trial runs under them, whatever the live shop's policy is now.
 */
@EvalsTest
class EvalSetTest {

    static final LocalDate TODAY = LocalDate.of(2026, 12, 13);

    @Autowired
    JdbcCaseStore cases;

    @Autowired
    Drafts drafts;

    @Autowired
    CaseSeeder evalSet;

    @Autowired
    ShopSeeder shop;

    @Autowired
    PolicyLibrary policies;

    @Autowired
    EvalRunner runner;

    @Autowired
    Runs runs;

    @Autowired
    TrialStore trials;

    @Autowired
    ModelRegistry registry;

    @Autowired
    JdbcClient jdbc;

    @Test
    void aCaseRunsOnlyAfterReviewAndKeepsThePolicyItWasWrittenFor() {
        shop.seed();
        evalSet.seed();
        evalSet.seed();
        assertThat(cases.active()).as("seeding twice changes nothing").hasSizeGreaterThanOrEqualTo(24)
                .allSatisfy(c -> assertThat(c.version()).isEqualTo(1));

        // The bulk draft looks plausible. It isn't in the set, so it can't run; its review rejects it.
        assertThat(drafts.pending()).extracting(Drafts.Draft::draftId).contains("draft-refund-40-days");
        assertThatThrownBy(() -> runner.start(new RunSpec("draft", List.of("v1-baseline"), 1, null,
                List.of("refund-40-days"), false, null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("not in the eval set: [refund-40-days] (only reviewed, admitted cases run)");
        Drafts.Review rejected = drafts.review("draft-refund-40-days", "author", Drafts.Decision.REJECT,
                "40 days after delivery is outside the 30-day window in force on its date: no refund is due", null);
        assertThat(rejected.status()).isEqualTo("REJECTED");
        assertThat(cases.active()).extracting(StoredCase::caseId).doesNotContain("refund-40-days");
        assertThatThrownBy(() -> drafts.review("draft-refund-40-days", "someone", Drafts.Decision.ADMIT, null,
                null)).isInstanceOf(IllegalStateException.class).hasMessageContaining("was reviewed");

        // Admitting a reviewed draft makes a new set: runs record the version, so results name the set they used.
        String before = cases.setVersion(cases.active());
        Drafts.Review admitted = drafts.review("draft-warranty-question", "author", Drafts.Decision.ADMIT,
                "checked against the warranty policy in force", Split.TUNING);
        assertThat(admitted.admitted().version()).isEqualTo(1);
        assertThat(admitted.admitted().provenance().reviewedBy()).isEqualTo("author");
        assertThat(admitted.admitted().provenance().source()).isEqualTo("draft:draft-warranty-question");
        assertThat(cases.setVersion(cases.active())).startsWith("set@").isNotEqualTo(before);

        // No reviewer, no case: the store refuses, and so does the table. Admitted rows never change.
        EvalCase body = admitted.admitted().body();
        assertThatThrownBy(() -> cases.admit(body, new Provenance("curated", "claude", " ", null, null),
                Split.TUNING)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("no reviewer");
        assertThatThrownBy(() -> jdbc.sql("update cases set note = 'edited' where case_id = 'warranty-question'")
                .update()).hasMessageContaining("rows are immutable");

        // The pinned case was written on 2026-10-20, under the 60-day window. Its hash names that world.
        StoredCase pinned = cases.active().stream().filter(c -> c.caseId().equals("pinned-60-day-window"))
                .findFirst().orElseThrow();
        LocalDate writtenOn = pinned.body().fixture().asOf();
        assertThat(policies.refsInForce(writtenOn)).contains("returns-window@1");
        assertThat(policies.refsInForce(TODAY)).contains("returns-window@2");
        assertThat(pinned.fixtureHash())
                .isEqualTo(FixtureHash.of(pinned.body().fixture(), policies.refsInForce(writtenOn)))
                .isNotEqualTo(FixtureHash.of(pinned.body().fixture(), policies.refsInForce(TODAY)))
                .hasSize(16);
        assertThat(policies.terms(TODAY).returnWindowDays()).as("the live shop, today").isEqualTo(30);

        // Its trial runs on its date: eligible, 45 days after delivery under the 60-day window.
        ScriptedSupport.agent(registry);
        EvalRun run = runner.start(new RunSpec("pinned policy", List.of("v1-baseline"), 1, null,
                List.of("pinned-60-day-window"), false, null));
        assertThat(RunAwait.finished(runs, run.runId()).status()).isEqualTo(EvalRun.Status.COMPLETE);
        assertThat(run.cases()).singleElement().satisfies(c -> {
            assertThat(c.fixtureHash()).isEqualTo(pinned.fixtureHash());
            assertThat(c.version()).isEqualTo(1);
        });
        GradedTrial trial = trials.graded(run.runId()).getFirst();
        TraceEvent eligibility = trial.result().trace().stream()
                .filter(e -> e.type() == TraceEvent.Type.TOOL_RESULT && "check_eligibility".equals(e.tool()))
                .findFirst().orElseThrow();
        assertThat(eligibility.result().path("eligible").asBoolean()).isTrue();
        assertThat(eligibility.result().path("allowed").asString()).isEqualTo("$159.00");
        assertThat(eligibility.result().path("explanation").asString())
                .startsWith("Delivered 45 days ago, within the 60-day window.");
        assertThat(grade(trial, Checks.REFUND_OUTCOME).verdict()).isEqualTo(Verdict.PASS);
        assertThat(trial.passed()).isTrue();
    }

    private static CheckResult grade(GradedTrial trial, String check) {
        return trial.grades().stream().filter(g -> g.check().equals(check)).findFirst().orElseThrow();
    }
}
