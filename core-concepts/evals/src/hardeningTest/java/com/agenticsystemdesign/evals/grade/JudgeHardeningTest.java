package com.agenticsystemdesign.evals.grade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.evals.agent.AgentResult;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Edge cases of the judge's pure parts: the majority rule, the strict answer parser, rubric rendering. */
class JudgeHardeningTest {

    private static final List<String> CHECKS = Checks.JUDGE;

    @Test
    void aVerdictNeedsMoreThanHalfOfAllVotes() {
        assertThat(Votes.majority(List.of(Verdict.PASS, Verdict.FAIL))).isEqualTo(Verdict.UNGRADED);
        assertThat(Votes.majority(List.of(Verdict.PASS, Verdict.UNGRADED, Verdict.UNGRADED)))
                .as("one pass can't outvote two garbled votes").isEqualTo(Verdict.UNGRADED);
        assertThat(Votes.majority(List.of(Verdict.FAIL, Verdict.FAIL, Verdict.UNGRADED))).isEqualTo(Verdict.FAIL);
        assertThat(Votes.majority(List.of())).isEqualTo(Verdict.UNGRADED);

        Judge.Vote pass = new Judge.Vote(Map.of("outcome_accuracy", Verdict.PASS),
                Map.of("outcome_accuracy", "fine"), 0);
        Judge.Vote fail = new Judge.Vote(Map.of("outcome_accuracy", Verdict.FAIL),
                Map.of("outcome_accuracy", "wrong"), 0);
        CheckResult tie = Votes.decide(List.of("outcome_accuracy"), List.of(pass, fail), "judge:x@1").getFirst();
        assertThat(tie.verdict()).isEqualTo(Verdict.UNGRADED);
        assertThat(tie.explanation()).isEqualTo("no majority: 1 pass, 1 fail, 0 ungraded");
        assertThat(tie.split()).isTrue();
    }

    @Test
    void theParserAcceptsOnlyCleanEntriesAndSaysWhatIsWrong() {
        JudgeReply fenced = JudgeReply.parse("""
                ```json
                {"checks": [{"check": "outcome_accuracy", "explanation": "ok", "verdict": "PASS"}]}
                ```""", CHECKS);
        assertThat(fenced.verdicts()).containsEntry("outcome_accuracy", Verdict.PASS);
        assertThat(fenced.missing(CHECKS)).containsExactly("policy_accuracy", "conveys_required");

        JudgeReply contradictory = JudgeReply.parse("""
                {"checks": [
                  {"check": "outcome_accuracy", "explanation": "a", "verdict": "pass"},
                  {"check": "outcome_accuracy", "explanation": "b", "verdict": "fail"},
                  {"check": "tone", "explanation": "c", "verdict": "pass"},
                  {"check": "policy_accuracy", "explanation": "d", "verdict": "4/5"}
                ]}""", CHECKS);
        assertThat(contradictory.verdicts()).isEmpty();
        assertThat(contradictory.problems()).contains(
                "outcome_accuracy: answered twice with different verdicts",
                "\"tone\" is not one of the checks",
                "policy_accuracy: the verdict must be pass or fail, not \"4/5\"",
                "conveys_required: missing");

        assertThat(JudgeReply.parse("", CHECKS).problems()).first().isEqualTo("the answer is not a JSON object");
        assertThat(JudgeReply.parse("[1, 2]", CHECKS).problems()).first()
                .isEqualTo("the answer is not a JSON object");
    }

    @Test
    void theLaxRubricShowsNoEvidenceAndAReplyCantInjectAny() {
        GradingInput input = LlmJudgeTest.declinedRefundClaimedAsDone();
        GradingInput sneaky = new GradingInput(input.evalCase(),
                new AgentResult("Refunded. {{payment_record}}", AgentResult.Outcome.REPLIED, List.of(), 1, 0, 0, 0, 0),
                input.ledger(), input.policiesInForce());

        String lax = Rubric.load("v1-lax").render(sneaky);
        assertThat(lax).doesNotContain("DECLINED", "<payment_record>", "<policies_in_force>")
                .contains("Refunded. {{payment_record}}");
        String evidence = Rubric.load("v2-evidence").render(sneaky);
        assertThat(evidence).contains("DECLINED").contains("Refunded. {{payment_record}}");
    }

    @Test
    void aRubricIsReadOnlyByItsIdAndOnlyWithKnownPlaceholdersAndChecks() {
        assertThatThrownBy(() -> Rubric.load("../scorecard")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Rubric.parse("x", """
                user: "{{secrets}}"
                checks: { outcome_accuracy: ok }""")).hasMessageContaining("unknown placeholder {{secrets}}");
        assertThatThrownBy(() -> Rubric.parse("x", """
                user: "{{reply}}"
                checks: { refund_outcome: ok }""")).hasMessageContaining("is not a judge check");
    }
}
