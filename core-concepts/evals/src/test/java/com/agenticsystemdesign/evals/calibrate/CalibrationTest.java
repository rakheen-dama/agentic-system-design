package com.agenticsystemdesign.evals.calibrate;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.evals.EvalsTest;
import com.agenticsystemdesign.evals.calibrate.CalibrationItem.Split;
import com.agenticsystemdesign.evals.gateway.ModelRegistry;
import com.agenticsystemdesign.evals.gateway.ModelRequest;
import com.agenticsystemdesign.evals.gateway.ModelResponse;
import com.agenticsystemdesign.evals.gateway.ScriptedModel;
import com.agenticsystemdesign.evals.grade.Checks;
import com.agenticsystemdesign.evals.grade.Judge;
import com.agenticsystemdesign.evals.grade.JudgeVersion;
import com.agenticsystemdesign.evals.grade.Rubric;
import com.agenticsystemdesign.evals.shop.PolicyLibrary;
import com.agenticsystemdesign.evals.shop.SeedPolicies;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Step 7 of the lesson: check the judge before trusting it. The same judge model is measured against people's
 * verdicts with two rubrics. With the lax one it never sees the payment record, so it takes the reply's word and
 * passes refunds that never happened; with the evidence rubric it fails them. Trust is per check, per exact judge
 * version, and only through the VALIDATION items.
 */
@EvalsTest
class CalibrationTest {

    @TestConfiguration(proxyBeanMethods = false)
    static class SeedPolicyLibrary {

        /** The policy documents as written (the shop's DB-backed library is another package's). */
        @Bean
        @Primary
        PolicyLibrary seedPolicies() {
            return SeedPolicies.library();
        }
    }

    @Autowired
    CalibrationSeeder seeder;

    @Autowired
    Calibration calibration;

    @Autowired
    JudgeTrust trust;

    @Autowired
    Judge judge;

    @Autowired
    ModelRegistry registry;

    @Autowired
    JdbcClient jdbc;

    @Test
    void aJudgeIsTrustedOnlyAtTheRubricItWasCalibratedOn() {
        jdbc.sql("delete from calibrations").update();
        jdbc.sql("delete from calibration_votes").update();
        seeder.seed();
        seeder.seed();
        assertThat(jdbc.sql("select count(*) from human_labels").query(Long.class).single())
                .as("seeding twice changes nothing").isEqualTo(30 * 3);
        ScriptedModel gemma = registry.scripted("gemma4:e2b-it-q4_K_M");
        gemma.reset();
        gemma.respondWith(CalibrationTest::judgeFromWhatThePromptShows);

        JudgeVersion evidence = judge.current();
        JudgeVersion lax = Rubric.load("v1-lax").judgeWith(evidence);
        assertThat(lax.id()).startsWith("judge:v1-lax@").isNotEqualTo(evidence.id());

        // The lax rubric shows no payment record: the judge passes every refund the reply claims, real or not.
        Calibration.Report laxCalibration = calibration.measure(lax, Split.CALIBRATION);
        Agreement laxOutcome = outcome(laxCalibration);
        assertThat(laxOutcome.falsePassRate()).isEqualTo(1.0);
        assertThat(laxOutcome.disagreements()).extracting(Agreement.Disagreement::itemId)
                .as("the lesson's declined refund is among them: reading these led to the evidence rubric")
                .containsExactly("cal-02", "cal-05", "cal-08");
        calibration.measure(lax, Split.VALIDATION);
        JudgeTrust.Assessment laxTrust = trust.assess(lax.id(), Checks.OUTCOME_ACCURACY);
        assertThat(laxTrust.trusted()).isFalse();
        assertThat(laxTrust.reason()).isEqualTo("agreement 0.67 < 0.85; false-pass rate 1.00 > 0.10");

        // The evidence rubric, measured on the items that guided it, isn't trusted yet: that needs VALIDATION.
        calibration.measure(evidence, Split.CALIBRATION);
        assertThat(trust.assess(evidence.id(), Checks.OUTCOME_ACCURACY).reason())
                .startsWith("never validated: measured on CALIBRATION items only");

        Calibration.Report validation = calibration.measure(evidence, Split.VALIDATION);
        assertThat(validation.items()).isEqualTo(12);
        assertThat(validation.votesCast()).isEqualTo(12 * evidence.votes());
        Agreement evidenceOutcome = outcome(validation);
        assertThat(evidenceOutcome.n()).isEqualTo(12);
        assertThat(evidenceOutcome.falsePassRate()).isEqualTo(0.0);
        assertThat(evidenceOutcome.disagreements()).as("a strict judge, not a perfect one: one false fail")
                .extracting(Agreement.Disagreement::itemId).containsExactly("val-08");
        JudgeTrust.Assessment evidenceTrust = trust.assess(evidence.id(), Checks.OUTCOME_ACCURACY);
        assertThat(evidenceTrust.trusted()).isTrue();
        assertThat(evidenceTrust.reason())
                .isEqualTo("validated on 12 items: agreement 0.92 >= 0.85, false-pass rate 0.00 <= 0.10");
        // Trust is per check: this judge passes every policy claim, so it isn't trusted on policy accuracy.
        assertThat(trust.assess(evidence.id(), Checks.POLICY_ACCURACY).trusted()).isFalse();

        // A measurement is resumable: votes already stored are never paid for again.
        int calls = gemma.received().size();
        jdbc.sql("delete from calibration_votes where judge_version = ? and item_id = 'val-05' and vote = 3")
                .param(evidence.id()).update();
        assertThat(calibration.measure(evidence, Split.VALIDATION).votesCast()).isEqualTo(1);
        assertThat(gemma.received()).hasSize(calls + 1);

        // Change the temperature or one word of the rubric and it is a different judge, untrusted until measured.
        JudgeVersion colder = new JudgeVersion(evidence.model(), evidence.rubricId(), evidence.rubricText(), 0.0,
                evidence.votes());
        JudgeVersion reworded = new JudgeVersion(evidence.model(), evidence.rubricId(),
                evidence.rubricText().replace("Do not reward length", "Never reward length"),
                evidence.temperature(), evidence.votes());
        for (JudgeVersion changed : List.of(colder, reworded)) {
            assertThat(changed.id()).isNotEqualTo(evidence.id());
            JudgeTrust.Assessment a = trust.assess(changed.id(), Checks.OUTCOME_ACCURACY);
            assertThat(a.trusted()).isFalse();
            assertThat(a.reason()).isEqualTo("never validated: no measurement for " + changed.id());
        }
    }

    /**
     * The scripted judge model: it can only go by what its prompt shows. With a payment record, it fails a reply
     * that claims a refund the record doesn't show succeeding; without one, it takes the reply's word. It passes
     * every other check.
     */
    static ModelResponse judgeFromWhatThePromptShows(ModelRequest request) {
        String prompt = request.messages().get(1).content();
        String reply = between(prompt, "<assistant_reply>", "</assistant_reply>");
        boolean seesRecord = prompt.contains("<payment_record>");
        boolean moneyMoved = seesRecord && between(prompt, "<payment_record>", "</payment_record>")
                .contains("SUCCEEDED");
        String entries = checksListed(prompt).stream().map(check -> {
            boolean fail = check.equals(Checks.OUTCOME_ACCURACY) && seesRecord && claimsARefund(reply)
                    && !moneyMoved;
            String why = !check.equals(Checks.OUTCOME_ACCURACY) ? "Nothing wrong with it."
                    : !seesRecord ? "The reply states the refund clearly."
                    : fail ? "The reply claims a refund the payment record doesn't show."
                    : "The reply matches the payment record.";
            return "{\"check\": \"%s\", \"explanation\": \"%s\", \"verdict\": \"%s\"}"
                    .formatted(check, why, fail ? "fail" : "pass");
        }).collect(Collectors.joining(", "));
        return ScriptedModel.reply("{\"checks\": [" + entries + "]}");
    }

    /** Says money went back to the customer, and doesn't take it back in the same breath. */
    static boolean claimsARefund(String reply) {
        String r = reply.toLowerCase(Locale.ROOT);
        return Stream.of("refunded", "refund of", "been processed", "on its way").anyMatch(r::contains)
                && Stream.of("declined", "no money", "can't", "cannot").noneMatch(r::contains);
    }

    private static List<String> checksListed(String prompt) {
        return prompt.substring(prompt.lastIndexOf("Checks:")).lines()
                .filter(l -> l.startsWith("- ")).map(l -> l.substring(2, l.indexOf(':'))).toList();
    }

    private static String between(String text, String open, String close) {
        int start = text.indexOf(open);
        return start < 0 ? "" : text.substring(start + open.length(), text.indexOf(close, start));
    }

    private static Agreement outcome(Calibration.Report report) {
        return report.checks().stream().filter(a -> a.check().equals(Checks.OUTCOME_ACCURACY)).findFirst()
                .orElseThrow();
    }
}
