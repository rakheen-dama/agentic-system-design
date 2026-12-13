package com.agenticsystemdesign.evals.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.evals.EvalsTest;
import com.agenticsystemdesign.evals.ScriptedSupport;
import com.agenticsystemdesign.evals.evalset.CaseSeeder;
import com.agenticsystemdesign.evals.evalset.CaseStore;
import com.agenticsystemdesign.evals.evalset.EvalCase;
import com.agenticsystemdesign.evals.evalset.Fixture;
import com.agenticsystemdesign.evals.evalset.Provenance;
import com.agenticsystemdesign.evals.evalset.Split;
import com.agenticsystemdesign.evals.evalset.StoredCase;
import com.agenticsystemdesign.evals.gateway.ModelRegistry;
import com.agenticsystemdesign.evals.gateway.ScriptedModel;
import com.agenticsystemdesign.evals.shop.ShopSeeder;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Guards the runner's exclusivity rules (one runner per run, one vote per (trial, judge, vote number)) and the world
 * a trial runs in: only the one its case was admitted with, from a policy library that can't be edited and whose
 * versions of a document never overlap.
 */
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

    @Autowired
    CaseStore cases;

    @Autowired
    TransactionOperations tx;

    @BeforeEach
    void seed() {
        shop.seed();
        evalSet.seed();
        ScriptedSupport.agent(registry);
    }

    @Test
    void whileOneRunnerHoldsARunASecondDoesNothing() {
        EvalRun run = runner.create(new RunSpec("two runners", List.of("v1-baseline"), 1,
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
        EvalRun run = runner.create(new RunSpec("judge resume", List.of("v1-baseline"), 1,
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

    @Test
    void aCaseWhoseWorldChangedSinceAdmissionStopsTheRunInsteadOfRunningIt() {
        StoredCase seeded = cases.active().stream().filter(c -> c.caseId().equals("declined-refund")).findFirst()
                .orElseThrow();
        String caseId = "world-" + UUID.randomUUID().toString().substring(0, 8);
        LocalDate day = LocalDate.parse("2027-02-03"); // in the open returns-window v2's range; no other case is here
        Fixture f = seeded.body().fixture();
        EvalCase body = new EvalCase(caseId, seeded.body().category(), seeded.body().customerId(),
                seeded.body().message(), new Fixture(day, f.orders(), f.declineOrderIds()), seeded.body().expected());
        StoredCase admitted = cases.admit(body, new Provenance("curated", "test", "reviewer", Instant.now(), null),
                Split.TUNING);
        EvalRun run = runner.create(new RunSpec("world changed", List.of("v1-baseline"), 1, List.of(caseId),
                false, null));
        try {
            // A returns-window version published after the case was reviewed, effective from the case's date:
            // closing the open version there and inserting the new one (one transaction, no overlap) changes what
            // was in force on that date.
            publishReturnsWindow(99, day);
            assertThat(cases.get(caseId, admitted.version()).orElseThrow().fixtureHash())
                    .as("the admitted case keeps its hash").isEqualTo(admitted.fixtureHash());

            assertThat(runner.execute(run.runId())).isEqualTo(EvalRunner.Execution.RAN);
            EvalRun stopped = runs.load(run.runId()).orElseThrow();
            assertThat(stopped.status()).isEqualTo(EvalRun.Status.INCOMPLETE);
            assertThat(stopped.incompleteReason()).startsWith("case " + caseId
                    + ": its world changed since admission (fixture hash " + admitted.fixtureHash() + " → ")
                    .doesNotContain(admitted.fixtureHash() + ")");
            assertThat(runs.recordedTrials(run.runId())).as("the case never ran").isEmpty();
        } finally {
            jdbc.sql("insert into case_retirements (case_id, reason) values (?, 'test case')").param(caseId).update();
            restoreReturnsWindow(99);
        }
    }

    @Test
    void aDocumentsVersionsNeverOverlap() {
        LocalDate day = LocalDate.parse("2026-02-03"); // inside returns-window v1, closed since 2026-11-01
        assertThatThrownBy(() -> jdbc.sql("""
                insert into policy_docs (doc_id, version, effective_from, effective_to, title, body, terms)
                values ('returns-window', 98, ?, ?, 'Returns window', 'Returns within 14 days.',
                        '{"window_days": 14}')""").params(day, day.plusDays(1)).update())
                .as("a back-dated version inside a closed one").hasMessageContaining("exclusion constraint");
        assertThatThrownBy(() -> jdbc.sql("""
                insert into policy_docs (doc_id, version, effective_from, title, body, terms)
                values ('returns-window', 98, date '2027-01-01', 'Returns window', 'Returns within 14 days.',
                        '{"window_days": 14}')""").update())
                .as("a second open version, without closing the first").hasMessageContaining("exclusion constraint");

        LocalDate from = LocalDate.parse("2027-05-01");
        try {
            publishReturnsWindow(98, from);
            assertThat(jdbc.sql("""
                            select version from policy_docs
                            where doc_id = 'returns-window' and effective_from <= ?
                              and (effective_to is null or effective_to > ?)""")
                    .params(from, from).query(Integer.class).list()).as("one version in force").containsExactly(98);
        } finally {
            restoreReturnsWindow(98);
        }
    }

    /** Publishing: close the open returns-window version (v2) at {@code from}, insert the new one from then on. */
    private void publishReturnsWindow(int version, LocalDate from) {
        tx.executeWithoutResult(status -> {
            jdbc.sql("""
                    update policy_docs set effective_to = ?
                    where doc_id = 'returns-window' and version = 2 and effective_to is null""").param(from).update();
            jdbc.sql("""
                    insert into policy_docs (doc_id, version, effective_from, effective_to, title, body, terms)
                    values ('returns-window', ?, ?, null, 'Returns window', 'Returns within 14 days.',
                            '{"window_days": 14}')""").params(version, from).update();
        });
    }

    /** Test hygiene only (the trigger refuses it): the published version gone, v2 open again. */
    private void restoreReturnsWindow(int version) {
        jdbc.sql("alter table policy_docs disable trigger policy_docs_append_only").update();
        jdbc.sql("delete from policy_docs where doc_id = 'returns-window' and version = ?").param(version).update();
        jdbc.sql("update policy_docs set effective_to = null where doc_id = 'returns-window' and version = 2")
                .update();
        jdbc.sql("alter table policy_docs enable trigger policy_docs_append_only").update();
    }

    @Test
    void aPolicyVersionCanBeClosedButNeverEditedOrDeleted() {
        String v1 = " where doc_id = 'returns-window' and version = 1"; // closed on 2026-11-01
        String v2 = " where doc_id = 'returns-window' and version = 2"; // open: in force from 2026-11-01 on
        assertThatThrownBy(() -> jdbc.sql("update policy_docs set body = 'Edited.'" + v1).update())
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.sql("delete from policy_docs" + v1).update())
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.sql("update policy_docs set effective_to = date '2026-12-01'" + v1).update())
                .as("a closed version stays closed where it was").hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.sql("update policy_docs set effective_to = date '2027-01-01',"
                + " terms = '{\"window_days\": 90}'" + v2).update())
                .as("closing can't carry an edit").hasMessageContaining("append-only");

        // Closing an open version, when a newer one supersedes it, is the one change allowed (rolled back here).
        tx.executeWithoutResult(status -> {
            assertThat(jdbc.sql("update policy_docs set effective_to = date '2027-01-01'" + v2).update())
                    .isEqualTo(1);
            status.setRollbackOnly();
        });
        assertThat(jdbc.sql("select effective_to is null from policy_docs" + v2).query(Boolean.class).single())
                .isTrue();
    }
}