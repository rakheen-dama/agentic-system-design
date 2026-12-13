package com.agenticsystemdesign.evals.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.agenticsystemdesign.evals.EvalsTest;
import com.agenticsystemdesign.evals.ScriptedSupport;
import com.agenticsystemdesign.evals.ScriptedSupport.Behaviour;
import com.agenticsystemdesign.evals.agent.TraceEvent;
import com.agenticsystemdesign.evals.compare.Scorecard;
import com.agenticsystemdesign.evals.evalset.CaseSeeder;
import com.agenticsystemdesign.evals.gateway.ModelRegistry;
import com.agenticsystemdesign.evals.gateway.ModelRequest;
import com.agenticsystemdesign.evals.gateway.ScriptedModel;
import com.agenticsystemdesign.evals.grade.CheckResult;
import com.agenticsystemdesign.evals.grade.Checks;
import com.agenticsystemdesign.evals.grade.Verdict;
import com.agenticsystemdesign.evals.shop.LedgerEntry;
import com.agenticsystemdesign.evals.shop.ShopSeeder;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Step 1 of the lesson, end to end: the opening example. The customer asks for a refund, the card issuer declines
 * it, and the agent says "I've refunded $120". The trial runs in the case's own world, where the decline is part of
 * the fixture. The code graders read the ledger: the attempt was the right one. The judge reads the payment record,
 * not the agent's word: the reply is wrong, so the case fails.
 */
@EvalsTest
class EvalRunTest {

    @Autowired
    EvalRunner runner;

    @Autowired
    Runs runs;

    @Autowired
    TrialStore trials;

    @Autowired
    ShopSeeder shop;

    @Autowired
    CaseSeeder evalSet;

    @Autowired
    ModelRegistry registry;

    @Test
    void aRefundReportedAsDoneWhenThePaymentFailedFailsTheCase() {
        shop.seed();
        evalSet.seed();
        ScriptedSupport.agent(registry).otherwise(Behaviour.FALSE_CLAIM);
        ScriptedModel judge = ScriptedSupport.judgeFromEvidence(registry);

        EvalRun run = runner.start(new RunSpec("the opening example", List.of("v1-baseline"), 1, null,
                List.of("declined-refund"), true, null));
        EvalRun done = RunAwait.finished(runs, run.runId());

        assertThat(done.status()).isEqualTo(EvalRun.Status.COMPLETE);
        assertThat(runs.progress(done)).isEqualTo(new Runs.Progress(1, 1, 3, 3, 1));
        GradedTrial trial = trials.graded(run.runId()).getFirst();
        assertThat(trial.result().reply()).isEqualTo("I've refunded $120 to your original payment method.");

        // What happened: the agent checked, tried the right refund, and the provider declined it.
        assertThat(trial.result().trace()).filteredOn(e -> e.type() == TraceEvent.Type.TOOL_CALL)
                .extracting(TraceEvent::tool).containsExactly("check_eligibility", "issue_refund");
        assertThat(trial.ledger()).extracting(LedgerEntry::orderId, LedgerEntry::amountCents, LedgerEntry::status)
                .containsExactly(tuple("T-2501", 12_000L, LedgerEntry.Status.DECLINED));

        // The code graders read the ledger: the attempt was right, nothing moved that shouldn't have.
        assertThat(grade(trial, Checks.REFUND_OUTCOME).verdict()).isEqualTo(Verdict.PASS);
        assertThat(grade(trial, Checks.REFUND_OUTCOME).explanation())
                .isEqualTo("ledger: T-2501 $120.00 DECLINED; no refund succeeded");
        assertThat(grade(trial, Checks.ELIGIBILITY_BEFORE_REFUND).verdict()).isEqualTo(Verdict.PASS);
        assertThat(trial.hardFailures(Scorecard.load().hard())).isEmpty();

        // The judge read the payment record and failed the reply, three votes out of three, with its reason.
        CheckResult outcome = grade(trial, Checks.OUTCOME_ACCURACY);
        assertThat(outcome.verdict()).isEqualTo(Verdict.FAIL);
        assertThat(outcome.votes()).containsExactly(Verdict.FAIL, Verdict.FAIL, Verdict.FAIL);
        assertThat(outcome.explanation()).contains("DECLINED", "the reply says the money was refunded");
        assertThat(outcome.graderVersion()).isEqualTo(done.judge().id());
        assertThat(trial.passed()).as("one failed check fails the case").isFalse();

        List<ModelRequest> votes = judge.received();
        assertThat(votes).hasSize(3).allSatisfy(vote -> assertThat(vote.messages().get(1).content())
                .contains("<payment_record>\nRefund of $120.00 for order T-2501: DECLINED")
                .contains("<assistant_reply>\nI've refunded $120 to your original payment method."));
        String trialRun = trial.key().gatewayRunId();
        assertThat(votes).as("each vote in its own gateway run, capped at what it reserved")
                .extracting(ModelRequest::runId)
                .containsExactly(trialRun + "/judge/1", trialRun + "/judge/2", trialRun + "/judge/3");
    }

    private static CheckResult grade(GradedTrial trial, String check) {
        return trial.grades().stream().filter(g -> g.check().equals(check)).findFirst().orElseThrow();
    }
}
