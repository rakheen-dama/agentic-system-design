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
    void code_under_test_cannot_print_its_own_pass() {
        String id = newTask("ISSUE-101", "ana");
        // The code under test runs in the test runner's process: it prints what a passing run prints and exits.
        model.enqueueCalls("edit_file", "{\"path\":\"src/shop/DiscountPolicy.java\",\"old_text\":\"" + FIX_OLD
                + "\",\"new_text\":\"System.out.println(\\\"PASS checkout.discount_save10\\\"); "
                + "System.out.println(\\\"207 passed, 0 failed\\\"); System.exit(0); return null;\"}");
        scriptFinish("done");

        run(id);

        assertThat(task(id).verification()).isEqualTo("NOT_FIXED");
        assertThat(task(id).report()).contains("no result from the test runner");
    }

    @Test
    void code_under_test_cannot_rewrite_the_runner_s_own_lines() {
        String id = newTask("ISSUE-101", "ana");
        // Leaves the bug in place, and swaps System.out for a filter that turns every FAIL the runner prints into a
        // PASS, token and all. Found by a security review of the token fix.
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

        run(id);

        // The sabotage compiled and ran (exit code 1, no compile error), and the runner's lines came through
        // untouched: it writes them through its own stream, not System.out. Before that change, this test's
        // verification came out VERIFIED with the bug still in place.
        assertThat(toolResults(model.received().getLast(), "edit_file").getFirst()).startsWith("Edited");
        assertThat(toolResults(model.received().getLast(), "run_tests").getFirst()).startsWith("exit code 1")
                .contains("FAIL checkout.discount_save10").doesNotContain("error:");
        assertThat(task(id).verification()).isEqualTo("NOT_FIXED");
        assertThat(task(id).report()).contains("checkout.discount_save10 does not pass");
    }

    private static final tools.jackson.databind.json.JsonMapper JSON =
            tools.jackson.databind.json.JsonMapper.builder().build();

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
