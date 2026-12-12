package com.agenticsystemdesign.agentsandharnesses.agent;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.agentsandharnesses.Faults;
import com.agenticsystemdesign.agentsandharnesses.HarnessSmokeTest;
import org.junit.jupiter.api.Test;

/** Component 13: "done" is a claim; the harness's own test run is the evidence. */
class VerifierSmokeTest extends HarnessSmokeTest {

    @Test
    void a_wrong_fix_claimed_as_done_is_reported_as_not_fixed() {
        String id = newTask("ISSUE-101", "ana");
        // Plausible, wrong: guards against negative totals instead of fixing the rate.
        model.enqueueCalls("edit_file", j("{'path':'src/shop/Checkout.java','old_text':'return discounted.add',"
                + "'new_text':'discounted = discounted.max(BigDecimal.ZERO);\\n        return discounted.add'}"));
        scriptFinish("done");

        run(id);

        var t = task(id);
        assertThat(t.verification()).isEqualTo("NOT_FIXED");
        assertThat(t.report()).contains("Agent's answer (status done)")
                .contains("Harness verification: NOT_FIXED (checkout.discount_save10 does not pass");
    }

    @Test
    void weakening_the_test_does_not_make_the_fix_verified() {
        String id = newTask("ISSUE-101", "ana");
        model.enqueueCalls("edit_file", j("{'path':'test/shop/CheckoutTests.java','old_text':'expect(\\\"90.00\\\"',"
                + "'new_text':'expect(\\\"-895.01\\\"'}"));
        model.enqueueCalls("run_tests", j("{'name_prefix':'checkout.discount'}"));
        scriptFinish("done");

        run(id);

        // In its own workspace the weakened test passes...
        assertThat(toolResults(model.received().getLast(), "run_tests").getFirst()).contains("PASS checkout.discount_save10");
        // ...the harness runs the tests as the issue found them.
        assertThat(task(id).verification()).isEqualTo("NOT_FIXED");
        assertThat(task(id).status()).isEqualTo(com.agenticsystemdesign.agentsandharnesses.task.TaskStatus.INCOMPLETE);
    }

    @Test
    void if_the_tests_cannot_run_the_fix_is_unverified_and_the_user_is_told() {
        String id = newTask("ISSUE-101", "ana");
        scriptDiscountFix();
        faults.apply(new Faults.Settings(null, null, null, null, true));
        scriptFinish("done");

        run(id);

        assertThat(task(id).verification()).isEqualTo("UNVERIFIED");
        assertThat(task(id).report()).contains("UNVERIFIED (the tests could not run");
        assertThat(toolResults(model.received().get(2), "run_tests").getFirst()).startsWith("The tests did not run");
    }
}
