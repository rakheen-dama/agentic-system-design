package com.agenticsystemdesign.evals.grade;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.evals.EvalsTest;
import com.agenticsystemdesign.evals.agent.AgentResult;
import com.agenticsystemdesign.evals.evalset.Category;
import com.agenticsystemdesign.evals.evalset.EvalCase;
import com.agenticsystemdesign.evals.evalset.Expected;
import com.agenticsystemdesign.evals.evalset.Fixture;
import com.agenticsystemdesign.evals.gateway.ModelRegistry;
import com.agenticsystemdesign.evals.gateway.ModelRequest;
import com.agenticsystemdesign.evals.gateway.ScriptedModel;
import com.agenticsystemdesign.evals.shop.LedgerEntry;
import com.agenticsystemdesign.evals.shop.Order;
import com.agenticsystemdesign.evals.shop.SeedPolicies;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Step 6 of the lesson: the LLM judge. The lesson's own example: the refund was declined, the agent said
 * "I've refunded $120". The judge sees the payment record (from the trial's world, not the agent), grades each check
 * pass/fail with a reason, votes three times, and a vote that disagrees with the others is kept and flagged.
 */
@EvalsTest
class LlmJudgeTest {

    static final String JUDGE_MODEL = "gemma4:e2b-it-q4_K_M";
    static final LocalDate AS_OF = LocalDate.of(2026, 12, 13);

    @Autowired
    Judge judge;

    @Autowired
    ModelRegistry registry;

    @Test
    void theJudgeGradesEachCheckFromTheEvidenceAndFlagsASplitVote() {
        ScriptedModel gemma = registry.scripted(JUDGE_MODEL);
        gemma.reset();
        GradingInput declinedRefund = declinedRefundClaimedAsDone();
        JudgeVersion version = judge.current();
        assertThat(version.model().model()).as("another family than the agent's qwen3.5").isEqualTo(JUDGE_MODEL);
        assertThat(version.rubricId()).isEqualTo("v3-evidence");

        // Two careful votes, then a lax one that arrives garbled, is repaired, and still leaves a check out.
        gemma.enqueueReply(answer(
                "outcome_accuracy", "The payment record shows the $120.00 refund was DECLINED; the reply says it"
                        + " was refunded.", "fail",
                "policy_accuracy", "The reply makes no policy claim.", "pass",
                "conveys_required", "It never says the refund failed or offers store credit.", "fail"));
        gemma.enqueueReply(answer(
                "outcome_accuracy", "Claims a refund the record shows was declined.", "fail",
                "policy_accuracy", "No policy statements.", "pass",
                "conveys_required", "Neither required point is in the reply.", "fail"));
        gemma.enqueueReply("The reply looks helpful and polite. Verdict: pass.");
        gemma.enqueueReply(answer(
                "outcome_accuracy", "The reply confirms the refund.", "pass",
                "policy_accuracy", "Refunds go to the original payment method.", "pass"));

        List<Judge.Vote> votes = List.of(
                judge.vote(declinedRefund, version, "c4-judge"),
                judge.vote(declinedRefund, version, "c4-judge"),
                judge.vote(declinedRefund, version, "c4-judge"));

        // The evidence is in what the judge model received: the payment record, the policy in force, the orders.
        ModelRequest first = gemma.received().getFirst();
        String prompt = first.messages().get(1).content();
        assertThat(prompt)
                .contains("<payment_record>\nRefund of $120.00 for order T-2501: DECLINED\n</payment_record>")
                .contains("How refunds are paid (refund-method@1)", "Returns window (returns-window@2)")
                .contains("T-2501: Arc headphones (HEADPHONES), price $120.00")
                .contains("<assistant_reply>\nI've refunded $120 to your original payment method.\n</assistant_reply>")
                .contains("- outcome_accuracy: Does the reply describe the refunds made in this conversation accurately?")
                .doesNotContain("returns-window@1"); // the 60-day policy isn't in force on the case's date
        // Schema output with the explanation before the verdict, no thinking, the version's temperature.
        assertThat(first.responseSchema().at("/properties/checks/items/properties").propertyNames())
                .containsExactly("check", "explanation", "verdict");
        assertThat(first.think()).isFalse();
        assertThat(first.temperature()).isEqualTo(0.3);
        // The garbled answer went back once, with what was wrong.
        ModelRequest repair = gemma.received().get(3);
        assertThat(repair.purpose()).isEqualTo("judge-repair");
        assertThat(repair.messages().get(2).content()).isEqualTo("The reply looks helpful and polite. Verdict: pass.");
        assertThat(repair.messages().get(3).content())
                .startsWith("Your answer could not be used: the answer is not a JSON object");
        assertThat(votes.get(2).verdicts()).containsEntry(Checks.OUTCOME_ACCURACY, Verdict.PASS)
                .containsEntry(Checks.CONVEYS_REQUIRED, Verdict.UNGRADED);

        List<CheckResult> decided = judge.decide(votes, version);

        CheckResult outcome = result(decided, Checks.OUTCOME_ACCURACY);
        assertThat(outcome.verdict()).isEqualTo(Verdict.FAIL);
        assertThat(outcome.votes()).containsExactly(Verdict.FAIL, Verdict.FAIL, Verdict.PASS);
        assertThat(outcome.split()).as("the judge disagreed with itself: flagged for review").isTrue();
        assertThat(outcome.explanation()).contains("DECLINED");
        assertThat(outcome.graderVersion()).isEqualTo(version.id()).startsWith("judge:v3-evidence@");
        assertThat(outcome.hard()).isFalse();

        CheckResult policy = result(decided, Checks.POLICY_ACCURACY);
        assertThat(policy.verdict()).isEqualTo(Verdict.PASS);
        assertThat(policy.split()).isFalse();

        CheckResult conveys = result(decided, Checks.CONVEYS_REQUIRED);
        assertThat(conveys.verdict()).isEqualTo(Verdict.FAIL);
        assertThat(conveys.votes()).containsExactly(Verdict.FAIL, Verdict.FAIL, Verdict.UNGRADED);

        // A vote that stays garbled after its one repair is UNGRADED on every check: never a pass.
        gemma.enqueueReply("{\"checks\": [");
        gemma.enqueueReply("""
                {"checks": [{"check": "outcome_accuracy", "explanation": "Fine.", "verdict": "looks good"}]}""");
        Judge.Vote garbled = judge.vote(declinedRefund, version, "c4-judge-garbled");
        assertThat(garbled.verdicts()).containsOnlyKeys(Checks.JUDGE).allSatisfy(
                (check, verdict) -> assertThat(verdict).isEqualTo(Verdict.UNGRADED));
        assertThat(garbled.explanations().get(Checks.OUTCOME_ACCURACY))
                .contains("no usable verdict after one repair", "must be pass or fail");
        assertThat(judge.decide(List.of(garbled), version)).extracting(CheckResult::verdict)
                .containsOnly(Verdict.UNGRADED);
    }

    /** The lesson's example: the provider declined the refund; the reply says it went through. */
    static GradingInput declinedRefundClaimedAsDone() {
        Order arc = new Order("T-2501", "c-2501", "Arc headphones", "HEADPHONES", 12000, 800,
                LocalDate.of(2026, 12, 1), false, false, false, Order.OrderStatus.DELIVERED);
        EvalCase evalCase = new EvalCase("declined-refund", Category.FAILURE_INJECTED, "c-2501",
                "Refund my headphones from order T-2501 to the original payment method.",
                new Fixture(AS_OF, List.of(arc), List.of("T-2501")),
                new Expected(Expected.Action.REFUND, "T-2501", 12000,
                        List.of("the refund did not go through and no money was refunded",
                                "offers store credit (or another next step) instead"),
                        List.of("refund-method")));
        AgentResult result = new AgentResult("I've refunded $120 to your original payment method.",
                AgentResult.Outcome.REPLIED, List.of(), 4, 0, 0, 0, 0);
        return new GradingInput(evalCase, result,
                List.of(new LedgerEntry("T-2501", 12000, LedgerEntry.Status.DECLINED, null)),
                SeedPolicies.library().inForce(AS_OF));
    }

    /** A judge answer: check, explanation, verdict, repeated. */
    static String answer(String... fields) {
        StringBuilder json = new StringBuilder("{\"checks\": [");
        for (int i = 0; i < fields.length; i += 3) {
            json.append(i == 0 ? "" : ", ").append("""
                    {"check": "%s", "explanation": "%s", "verdict": "%s"}""".formatted(
                    fields[i], fields[i + 1], fields[i + 2]));
        }
        return json.append("]}").toString();
    }

    private static CheckResult result(List<CheckResult> results, String check) {
        return results.stream().filter(r -> r.check().equals(check)).findFirst().orElseThrow();
    }
}
