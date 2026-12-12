package com.agenticsystemdesign.agentsandharnesses.agent;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.agentsandharnesses.HarnessSmokeTest;
import com.agenticsystemdesign.agentsandharnesses.gateway.ScriptedModel;
import com.agenticsystemdesign.agentsandharnesses.task.TaskIntake;
import com.agenticsystemdesign.agentsandharnesses.task.TaskStatus;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** Component 9: what stops a run that doesn't stop itself, and what it reports when it does. */
class RunLimitsSmokeTest extends HarnessSmokeTest {

    @Test
    void a_run_that_keeps_going_is_asked_to_wrap_up_then_stopped_with_its_findings() {
        String id = newTask("ISSUE-103", "ana", new TaskIntake.Limits(5, null, null, null));
        AtomicInteger n = new AtomicInteger();
        model.enqueueCalls("note_finding", j("{'finding':'Money.format rounds DOWN; receipts truncate 6.495 to 6.49'}"));
        model.respondWith(r -> ScriptedModel.toolCalls(ScriptedModel.call("search_code",
                j("{'query':'format" + n.incrementAndGet() + "'}"))));  // a new search every time: no repeat

        run(id);

        var t = task(id);
        assertThat(t.status()).isEqualTo(TaskStatus.INCOMPLETE);
        assertThat(t.stopReason()).isEqualTo("turn limit reached (5 model calls)");
        assertThat(model.received()).hasSize(5);
        assertThat(text(model.received().get(3))).contains("only 2 model calls are left. Wrap up now");
        assertThat(t.report()).contains("Stopped by the harness").contains("Money.format rounds DOWN");
    }

    @Test
    void the_hard_deadline_ends_the_run_even_in_the_middle_of_a_slow_model_call() {
        String id = newTask("ISSUE-101", "ana", new TaskIntake.Limits(null, 1, 2, null));
        model.enqueueCalls("note_finding", j("{'finding':'checkout.discount_save10 fails with -895.01'}"));
        model.enqueue(r -> {
            sleep(1200); // past the soft deadline: the next turn starts with a wrap-up note
            return ScriptedModel.toolCalls(ScriptedModel.call("search_code", j("{'query':'SAVE10'}")));
        });
        model.enqueue(r -> {
            sleep(5000); // the model is still thinking when the hard deadline passes
            return ScriptedModel.reply("too late");
        });

        long start = System.currentTimeMillis();
        run(id);

        var t = task(id);
        assertThat(t.status()).isEqualTo(TaskStatus.INCOMPLETE);
        assertThat(t.stopReason()).isEqualTo("hard deadline reached during a model call");
        assertThat(System.currentTimeMillis() - start).isLessThan(4500);
        assertThat(text(model.received().get(2))).contains("soft deadline (1 s) has passed");
        assertThat(t.report()).contains("checkout.discount_save10 fails with -895.01");
    }

    @Test
    void the_same_call_over_and_over_gets_a_nudge_then_a_stop() {
        String id = newTask("ISSUE-101", "ana");
        model.respondWith(r -> ScriptedModel.toolCalls(ScriptedModel.call("read_file",
                j("{'path':'src/shop/Checkout.java'}"))));

        run(id);

        var t = task(id);
        assertThat(t.stopReason())
                .isEqualTo("stuck: read_file called 5 times with the same arguments and the same result");
        assertThat(text(model.received().get(3))).contains("you have called read_file 3 times")
                .contains("got the same result each time");
        assertThat(model.received()).hasSize(5);
    }

    @Test
    void running_the_tests_again_after_each_edit_is_progress_not_a_loop() {
        String id = newTask("ISSUE-101", "ana");
        // Two wrong edits and the right one, each followed by the same run_tests call: 4 runs, 3 different results.
        model.enqueueCalls("run_tests", j("{'name_prefix':'checkout.discount'}"));
        model.enqueueCalls("edit_file", j("{'path':'src/shop/DiscountPolicy.java','old_text':'new BigDecimal(\\\"25\\\")',"
                + "'new_text':'new BigDecimal(\\\"0.25\\\")'}"));
        model.enqueueCalls("run_tests", j("{'name_prefix':'checkout.discount'}"));
        model.enqueueCalls("edit_file", j("{'path':'src/shop/Checkout.java','old_text':'subtract(','new_text':'add('}"));
        model.enqueueCalls("run_tests", j("{'name_prefix':'checkout.discount'}"));
        model.enqueueCalls("edit_file", j("{'path':'src/shop/Checkout.java','old_text':'add(discounts',"
                + "'new_text':'subtract(discounts'}"));
        scriptDiscountFix();
        scriptFinish("done");

        run(id);

        var t = task(id);
        assertThat(t.status()).isEqualTo(TaskStatus.DONE);
        assertThat(t.verification()).isEqualTo("VERIFIED");
        assertThat(text(model.received().getLast())).doesNotContain("you have called run_tests");
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
