package com.agenticsystemdesign.agentsandharnesses.agent;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.agentsandharnesses.HarnessSmokeTest;
import com.agenticsystemdesign.agentsandharnesses.gateway.Message;
import com.agenticsystemdesign.agentsandharnesses.gateway.ModelRequest;
import com.agenticsystemdesign.agentsandharnesses.task.TaskStatus;
import java.nio.file.Files;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Component 4: the loop. The model only asks; the harness runs, appends and asks again, until "done". */
class AgentLoopSmokeTest extends HarnessSmokeTest {

    @Test
    void the_loop_follows_the_bug_through_the_files_and_the_harness_verifies_the_fix() throws Exception {
        String id = newTask("ISSUE-101", "ana");
        scriptDiscountInvestigation();
        scriptDiscountFix();
        scriptFinish("done");

        assertThat(run(id)).isEqualTo(AgentLoop.Outcome.FINISHED);

        var t = task(id);
        assertThat(t.status()).isEqualTo(TaskStatus.DONE);
        assertThat(t.verification()).isEqualTo("VERIFIED");
        assertThat(t.turns()).isEqualTo(6);
        assertThat(Files.readString(workspace(id).resolve("src/shop/DiscountPolicy.java"))).contains(FIX_NEW);

        List<ModelRequest> requests = model.received();
        // The model is stateless: each call carries everything before it, and nothing is ever rewritten.
        for (int i = 1; i < requests.size(); i++) {
            assertThat(requests.get(i).messages()).startsWith(requests.get(i - 1).messages().toArray(Message[]::new));
        }
        // The first test run's failure is in front of the model when it picks what to read next.
        assertThat(toolResults(requests.get(1), "run_tests").getFirst())
                .contains("FAIL checkout.discount_save10: expected <90.00> but was <-895.01>");
        // Every result is linked to the call it answers.
        ModelRequest last = requests.getLast();
        var calls = last.messages().stream().flatMap(m -> m.toolCalls().stream()).map(c -> c.id()).toList();
        var answered = last.messages().stream().filter(m -> m.role() == Message.Role.TOOL)
                .map(Message::toolCallId).toList();
        assertThat(answered).containsExactlyElementsOf(calls); // every call has its result, in order
        assertThat(t.report()).contains("Harness verification: VERIFIED").contains("DiscountPolicy.rateFor returns 10");
    }

    @Test
    void an_answer_without_tool_calls_ends_the_run_and_is_still_checked() {
        String id = newTask("ISSUE-101", "ana");
        model.enqueueReply("The discount code is probably fine; I think it's a display issue.");

        run(id);

        var t = task(id);
        assertThat(t.stopReason()).isEqualTo("model: done");      // the model says it's done...
        assertThat(t.verification()).isEqualTo("NOT_FIXED");      // ...the harness's test run says otherwise...
        assertThat(t.status()).isEqualTo(TaskStatus.INCOMPLETE);   // ...so the task is not DONE
        assertThat(model.received()).hasSize(1);
    }
}
