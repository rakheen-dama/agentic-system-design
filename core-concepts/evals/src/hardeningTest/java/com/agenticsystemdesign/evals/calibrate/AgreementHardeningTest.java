package com.agenticsystemdesign.evals.calibrate;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.evals.grade.Verdict;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Edge cases of the agreement numbers: several reviewers, NA labels, UNGRADED verdicts, no failures at all. */
class AgreementHardeningTest {

    @Test
    void itemsTheReviewersDisagreeOnAreSetAsideNotCounted() {
        Map<String, List<Verdict>> humans = Map.of(
                "a", List.of(Verdict.FAIL, Verdict.FAIL),
                "b", List.of(Verdict.FAIL, Verdict.PASS),   // contested
                "c", List.of(Verdict.PASS),
                "d", List.of(Verdict.NA));                   // not a reference either
        Map<String, Verdict> judge = Map.of("a", Verdict.PASS, "b", Verdict.PASS, "c", Verdict.PASS,
                "d", Verdict.PASS);

        Agreement a = Agreement.measure("outcome_accuracy", humans, judge);

        assertThat(a.n()).isEqualTo(2);
        assertThat(a.contested()).containsExactly("b", "d");
        assertThat(a.agreement()).isEqualTo(0.5);
        assertThat(a.falsePassRate()).isEqualTo(1.0);
        assertThat(a.falseFailRate()).isEqualTo(0.0);
        assertThat(a.disagreements()).containsExactly(
                new Agreement.Disagreement("a", Verdict.FAIL, Verdict.PASS));
    }

    @Test
    void anUngradedVerdictNeverAgreesButIsNotAFalsePass() {
        Agreement a = Agreement.measure("outcome_accuracy",
                Map.of("a", List.of(Verdict.FAIL), "b", List.of(Verdict.FAIL)),
                Map.of("a", Verdict.UNGRADED, "b", Verdict.FAIL));

        assertThat(a.n()).isEqualTo(2);
        assertThat(a.agreement()).isEqualTo(0.5);
        assertThat(a.falsePassRate()).isEqualTo(0.0);
        assertThat(a.falseFailRate()).as("no item people passed").isNull();
    }

    @Test
    void withoutAnyItemPeopleFailedTheFalsePassRateIsUnmeasured() {
        Agreement a = Agreement.measure("policy_accuracy", Map.of("a", List.of(Verdict.PASS)),
                Map.of("a", Verdict.PASS));

        assertThat(a.agreement()).isEqualTo(1.0);
        assertThat(a.falsePassRate()).isNull();
    }
}
