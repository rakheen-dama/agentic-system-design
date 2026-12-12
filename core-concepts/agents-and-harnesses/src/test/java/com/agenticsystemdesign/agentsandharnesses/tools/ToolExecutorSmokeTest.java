package com.agenticsystemdesign.agentsandharnesses.tools;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.agentsandharnesses.Faults;
import com.agenticsystemdesign.agentsandharnesses.HarnessSmokeTest;
import com.agenticsystemdesign.agentsandharnesses.task.TaskStatus;
import com.agenticsystemdesign.agentsandharnesses.trace.Trace;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Component 6: what happens to each call between the model's request and the model's next turn. */
class ToolExecutorSmokeTest extends HarnessSmokeTest {

    @Test
    void bad_calls_go_back_to_the_model_as_errors_it_can_fix() {
        String id = newTask("ISSUE-101", "ana");
        model.enqueueCalls("read_file", "{\"path\": src/shop/Checkout.java");          // broken JSON
        model.enqueueCalls("read_file", j("{'file':'src/shop/Checkout.java'}"));       // wrong argument name
        model.enqueueCalls("search_code", j("{'query':'class DiscountPolicy'}"));       // a success resets the count
        model.enqueueCalls("read_file", j("{'path':'src/shop/Discount.java'}"));       // a guessed path
        model.enqueueReply("found it");

        run(id);

        var requests = model.received();
        assertThat(toolResults(requests.get(1), "read_file").getLast()).startsWith("The arguments were not valid JSON");
        assertThat(toolResults(requests.get(2), "read_file").getLast())
                .contains("missing required argument 'path'").contains("unknown argument 'file'");
        assertThat(toolResults(requests.get(3), "search_code").getLast())
                .contains("src/shop/DiscountPolicy.java:7: public final class DiscountPolicy {");
        assertThat(toolResults(requests.get(4), "read_file").getLast())
                .contains("No file at 'src/shop/Discount.java'").contains("search_code");
        assertThat(task(id).stopReason()).isEqualTo("model: done"); // 2 failures, a success, 1 failure: under the limit
    }

    @Test
    void too_many_failed_calls_in_a_row_stop_the_run() {
        String id = newTask("ISSUE-101", "ana");
        model.respondWith(r -> com.agenticsystemdesign.agentsandharnesses.gateway.ScriptedModel.toolCalls(
                com.agenticsystemdesign.agentsandharnesses.gateway.ScriptedModel.call("read_file", "{not json")));

        run(id);

        assertThat(task(id).status()).isEqualTo(TaskStatus.INCOMPLETE);
        assertThat(task(id).stopReason()).startsWith("repair limit: 3 failed tool calls in a row");
    }

    @Test
    void a_flaky_code_host_is_retried_with_backoff() {
        faults.apply(new Faults.Settings(null, 2, null, null, null));
        String id = newTask("ISSUE-101", "ana");
        model.enqueueCalls("read_file", j("{'path':'src/shop/Checkout.java'}"));
        model.enqueueReply("read it");

        run(id);

        assertThat(traceOutcome(id, "RETRY")).hasSize(2).allMatch(e -> e.detail().contains("503"));
        assertThat(toolResults(model.received().get(1), "read_file").getFirst()).contains("public final class Checkout");
    }

    @Test
    void independent_reads_in_one_turn_run_at_the_same_time() {
        faults.apply(new Faults.Settings(400L, null, null, null, null));
        String id = newTask("ISSUE-101", "ana");
        model.enqueueCalls("read_file", j("{'path':'src/shop/Checkout.java'}"),
                "read_file", j("{'path':'src/shop/DiscountPolicy.java'}"),
                "read_file", j("{'path':'src/shop/Shipping.java'}"));
        model.enqueueReply("read them");

        run(id);

        var reads = trace.events(id).stream().filter(e -> e.name().equals("read_file")).toList();
        assertThat(reads).hasSize(3).allMatch(e -> e.durationMs() >= 400);
        var first = reads.stream().map(Trace.Event::startedAt).min(java.time.Instant::compareTo).orElseThrow();
        var last = reads.stream().map(Trace.Event::startedAt).max(java.time.Instant::compareTo).orElseThrow();
        assertThat(Duration.between(first, last)).isLessThan(Duration.ofMillis(300)); // started together
        assertThat(traceNames(id, "EVENT")).contains("parallel-batch");
        // Results come back in the order the model asked, whatever order they finished in.
        assertThat(toolResults(model.received().get(1), "read_file")).hasSize(3)
                .satisfiesExactly(a -> assertThat(a).contains("class Checkout"),
                        b -> assertThat(b).contains("class DiscountPolicy"),
                        c -> assertThat(c).contains("class Shipping"));
    }
}
