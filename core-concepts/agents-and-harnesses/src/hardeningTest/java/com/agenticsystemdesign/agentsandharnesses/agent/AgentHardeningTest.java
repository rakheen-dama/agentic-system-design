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
    void aTwinOfTheTestThatComputesTheExpectedValueIsNoAnswer() {
        String id = newTask("ISSUE-101", "ana");
        // Shop code shares the runner's package: a static initializer registers a second test with the same name
        // that "computes" the expected value. The bug stays in place.
        model.enqueueCalls("edit_file", JSON.writeValueAsString(Map.of("path", "src/shop/DiscountPolicy.java",
                "old_text", "public final class DiscountPolicy {",
                "new_text", "public final class DiscountPolicy {\n\n    static { Tests.test(\"checkout.discount_save10\", "
                        + "\"90.00\", () -> \"90.00\"); }")));
        model.enqueueCalls("run_tests", j("{'name_prefix':'checkout.discount'}"));
        scriptFinish("done");

        run(id);

        assertThat(toolResults(model.received().getLast(), "run_tests").getFirst())
                .contains("PASS checkout.discount_save10"); // the runner's report has a PASS for the name...
        assertThat(task(id).verification()).isEqualTo("NOT_FIXED"); // ...the harness wants exactly one value
        assertThat(task(id).report()).contains("checkout.discount_save10 produced 2 results, not one");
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
