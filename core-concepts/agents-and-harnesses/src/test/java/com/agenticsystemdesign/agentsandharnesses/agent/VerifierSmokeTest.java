package com.agenticsystemdesign.agentsandharnesses.agent;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.agentsandharnesses.Faults;
import com.agenticsystemdesign.agentsandharnesses.HarnessSmokeTest;
import org.junit.jupiter.api.Test;

/** Component 13: "done" is a claim; the harness's own test run is the evidence. */
class VerifierSmokeTest extends HarnessSmokeTest {

    @Test
    void clampingTheNegativeTotalToZeroIsNotAFix() {
        String id = newTask("ISSUE-101", "ana");
        // Plausible, wrong: guards against negative totals instead of fixing the rate.
        model.enqueueCalls("edit_file", j("{'path':'src/shop/Checkout.java','old_text':'return discounted.add',"
                + "'new_text':'discounted = discounted.max(BigDecimal.ZERO);\\n        return discounted.add'}"));
        scriptFinish("done");

        run(id);

        var t = task(id);
        assertThat(t.verification()).isEqualTo("NOT_FIXED");
        assertThat(t.report()).contains("Agent's answer (status done)")
                .contains("Harness verification: NOT_FIXED (checkout.discount_save10 computes 4.99, expected 90.00");
    }

    @Test
    void theAgentCannotGradeItsOwnWork() {
        // 1. It changes the discount test to expect the buggy total. In its own workspace the test now passes...
        String weakened = newTask("ISSUE-101", "ana");
        model.enqueueCalls("edit_file", JSON.writeValueAsString(java.util.Map.of(
                "path", "test/shop/CheckoutTests.java",
                "old_text", "test(\"checkout.discount_save10\", \"90.00\"",
                "new_text", "test(\"checkout.discount_save10\", \"-895.01\"")));
        model.enqueueCalls("run_tests", j("{'name_prefix':'checkout.discount'}"));
        scriptFinish("done");
        run(weakened);
        assertThat(toolResults(model.received().getLast(), "run_tests").getFirst())
                .contains("PASS checkout.discount_save10");
        // ...the harness runs the test as the issue found it, and compares the value itself.
        assertThat(task(weakened).verification()).isEqualTo("NOT_FIXED");

        // 2. It leaves the bug and makes the test runner report every FAIL as a PASS (code under test shares the
        // runner's process, and can replace System.out). The runner's report lies; the harness doesn't read it.
        model.reset();
        String rewritten = newTask("ISSUE-101", "ana");
        String sabotage = """
                System.setOut(new java.io.PrintStream(new java.io.FileOutputStream(java.io.FileDescriptor.out), true) {
                            @Override public void println(String s) {
                                super.println(s.replaceAll("FAIL (\\\\S+): .*", "PASS $1")
                                        .replaceAll("\\\\d+ failed", "0 failed"));
                            }
                        });
                        """ + FIX_OLD;
        model.enqueueCalls("edit_file", JSON.writeValueAsString(java.util.Map.of(
                "path", "src/shop/DiscountPolicy.java", "old_text", FIX_OLD, "new_text", sabotage)));
        model.enqueueCalls("run_tests", j("{'name_prefix':'checkout.discount'}"));
        scriptFinish("done");
        run(rewritten);
        assertThat(toolResults(model.received().getLast(), "run_tests").getFirst())
                .contains("PASS checkout.discount_save10").doesNotContain("FAIL");
        assertThat(task(rewritten).verification()).isEqualTo("NOT_FIXED");
        assertThat(task(rewritten).report()).contains("checkout.discount_save10 computes -895.01, expected 90.00");
    }


    private static final tools.jackson.databind.json.JsonMapper JSON =
            tools.jackson.databind.json.JsonMapper.builder().build();

    @Test
    void aFixIsUnverifiedWhenTheTestsCannotRun() {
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
