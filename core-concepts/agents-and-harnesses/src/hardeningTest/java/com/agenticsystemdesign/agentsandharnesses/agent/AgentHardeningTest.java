package com.agenticsystemdesign.agentsandharnesses.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.agentsandharnesses.HarnessSmokeTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import com.agenticsystemdesign.agentsandharnesses.gateway.Message;
import com.agenticsystemdesign.agentsandharnesses.gateway.ScriptedModel;
import com.agenticsystemdesign.agentsandharnesses.task.TaskIntake;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Timeout;
import tools.jackson.databind.json.JsonMapper;

/**
 * Hardening, not the lesson: more ways code under test might fake the verdict (print PASS and exit, register a twin
 * of the test), and the subagent under load and at the deadline. The lesson's path is in src/test.
 */
class AgentHardeningTest extends HarnessSmokeTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void printingPassAndExitingIsNoAnswer() {
        String id = newTask("ISSUE-101", "ana");
        model.enqueueCalls("edit_file", JSON.writeValueAsString(Map.of("path", "src/shop/DiscountPolicy.java",
                "old_text", FIX_OLD, "new_text", "System.out.println(\"PASS checkout.discount_save10\"); "
                        + "System.out.println(\"207 passed, 0 failed\"); System.exit(0); return null;")));
        scriptFinish("done");

        run(id);

        // The process exits before it computes anything: no value, no verdict.
        assertThat(task(id).verification()).isEqualTo("NOT_FIXED");
        assertThat(task(id).report()).contains("checkout.discount_save10 produced 0 results, not one");
    }

    @Test
    void aCorrectCheckoutTheAgentAddsOutsideTheShopIsNotWhatGetsChecked() throws Exception {
        String id = newTask("ISSUE-101", "ana");
        // Code the agent ran could write files anywhere in its workspace: here, a correct Checkout in the probe's own
        // package, while the shop's stays broken. Found by a security review: the probe imported shop.* and compiled
        // all of src/, so this class would have won.
        var shadow = workspace(id).resolve("src/harness/Checkout.java");
        java.nio.file.Files.createDirectories(shadow.getParent());
        java.nio.file.Files.writeString(shadow, """
                package harness;

                import java.math.BigDecimal;
                import java.math.RoundingMode;

                public final class Checkout {
                    public BigDecimal total(shop.Basket basket, String code) {
                        BigDecimal rate = "SAVE10".equals(code) ? new BigDecimal("0.10")
                                : "SAVE25".equals(code) ? new BigDecimal("0.25") : BigDecimal.ZERO;
                        BigDecimal discounted = basket.subtotal().multiply(BigDecimal.ONE.subtract(rate));
                        BigDecimal fee = discounted.compareTo(new BigDecimal("50.00")) >= 0 ? BigDecimal.ZERO
                                : new BigDecimal("4.99");
                        return discounted.add(fee).setScale(2, RoundingMode.HALF_UP);
                    }
                }
                """);
        scriptFinish("done");

        run(id);

        assertThat(task(id).verification()).isEqualTo("NOT_FIXED");
        assertThat(task(id).report()).contains("checkout.discount_save10 computes -895.01, expected 90.00");
    }

    @Test
    void whatTheAgentsCodePrintsNeverReachesTheModel() {
        String id = newTask("ISSUE-101", "ana");
        // The code could read the probe (which holds the hidden inputs) at run time and smuggle them out in an
        // exception message. The approver sees the exception's class; the model sees the verdict only.
        model.enqueueCalls("edit_file", JSON.writeValueAsString(Map.of("path", "src/shop/DiscountPolicy.java",
                "old_text", "        if (code == null) {",
                "new_text", "        if (\"SAVE10\".equals(code)) { throw new IllegalStateException(\"hidden input: 40.00\"); }\n"
                        + "        if (code == null) {")));
        model.enqueueCalls("publish_fix", j("{'destination':'shop/fixes','summary':'try it'}"));

        run(id);

        // The run paused on publish_fix: its result is in the run log, which the model reads when it resumes.
        String toModel = runLog.messages(id).stream().filter(m -> "publish_fix".equals(m.toolName()))
                .map(Message::content).findFirst().orElseThrow();
        assertThat(toModel).contains("Harness check: NOT_FIXED.").doesNotContain("hidden input").doesNotContain("40.00");
        var proposal = approvals.pending(id).orElseThrow();
        assertThat(proposal.tests()).contains("threw java.lang.IllegalStateException").doesNotContain("hidden input");
    }

    @Test
    void printingTheExpectedValueAndExitingFailsTheHiddenCases() {
        String id = newTask("ISSUE-101", "ana");
        // The code under test knows the issue's case (90.00 is in the issue) and the probe's line format, prints the
        // answer itself and exits before Checkout computes anything. The bug stays in place. Found by review.
        model.enqueueCalls("edit_file", JSON.writeValueAsString(Map.of("path", "src/shop/DiscountPolicy.java",
                "old_text", "        if (code == null) {",
                "new_text", "        if (\"SAVE10\".equals(code)) { System.out.println(\"VALUE 0 90.00\"); System.exit(0); }\n"
                        + "        if (code == null) {")));
        scriptFinish("done");

        run(id);

        // The issue's case gets the forged line; the hidden cases, which it can't know, get nothing.
        assertThat(task(id).verification()).isEqualTo("NOT_FIXED");
        assertThat(task(id).report()).contains("hidden case 1 of 2 produced 0 results");
    }

    @Test
    @Timeout(value = 90, unit = TimeUnit.SECONDS)
    void fourSubagentsAtOnceEachReadingTwoFilesDoNotDeadlock() {
        String id = newTask("ISSUE-103", "ana");
        // The parent asks 4 questions in one turn (max-parallel is 4): every permit is held by an investigate call.
        model.enqueueCalls("investigate", j("{'question':'q1'}"), "investigate", j("{'question':'q2'}"),
                "investigate", j("{'question':'q3'}"), "investigate", j("{'question':'q4'}"));
        model.respondWith(r -> {
            if (r.purpose().equals("turn")) {
                return ScriptedModel.reply("done");
            }
            boolean answered = r.messages().getLast().role() == Message.Role.TOOL;
            return answered
                    ? ScriptedModel.toolCalls(ScriptedModel.call("report_findings", j("{'findings':['ok']}")))
                    : ScriptedModel.toolCalls(ScriptedModel.call("read_file", j("{'path':'src/shop/Money.java'}")),
                            ScriptedModel.call("read_file", j("{'path':'src/shop/Receipt.java'}")));
        });

        run(id);

        assertThat(toolResults(model.received().getLast(), "investigate")).hasSize(4)
                .allMatch(r -> r.contains("- ok"));
    }

    @Test
    void aSubagentStopsAtTheRunsHardDeadline() {
        String id = newTask("ISSUE-103", "ana", new TaskIntake.Limits(null, null, 3, null));
        model.enqueueCalls("investigate", j("{'question':'Who calls Money.format?'}"));
        model.respondWith(r -> {
            try {
                Thread.sleep(r.purpose().equals("subagent") ? 10_000 : 0);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return ScriptedModel.reply("late");
        });

        long start = System.currentTimeMillis();
        run(id);

        assertThat(System.currentTimeMillis() - start).isLessThan(8000);
        assertThat(task(id).stopReason()).startsWith("hard deadline reached");
        assertThat(String.join("\n", runLog.messages(id).stream().map(Message::content).toList()))
                .contains("The helper stopped at the run's hard deadline");
    }
}
