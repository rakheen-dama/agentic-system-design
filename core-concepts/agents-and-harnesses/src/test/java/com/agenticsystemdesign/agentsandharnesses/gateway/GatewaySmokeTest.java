package com.agenticsystemdesign.agentsandharnesses.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.agentsandharnesses.HarnessSmokeTest;
import com.agenticsystemdesign.agentsandharnesses.task.TaskIntake;
import com.agenticsystemdesign.agentsandharnesses.task.TaskStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Component 1: every call priced, traced, capped and retried in one place. */
class GatewaySmokeTest extends HarnessSmokeTest {

    @Autowired ModelGateway gateway;

    @Test
    void a_call_that_could_pass_the_task_budget_is_never_sent() {
        // Each call reserves its worst case (all input at the dearest rate, the whole reply limit) before sending.
        String id = newTask("ISSUE-101", "ana", new TaskIntake.Limits(null, null, null, 0.001));
        model.respondWith(r -> ScriptedModel.toolCalls(ScriptedModel.call("search_code", j("{'query':'SAVE10'}"))));

        run(id);

        var t = task(id);
        assertThat(t.status()).isEqualTo(TaskStatus.INCOMPLETE);
        assertThat(t.stopReason()).contains("refused a model call");
        assertThat(trace.summary(id).modelCalls()).isPositive();
        assertThat(trace.summary(id).costUsd()).isLessThanOrEqualTo(0.001);
        assertThat(model.received()).hasSize(trace.summary(id).modelCalls());
    }

    @Test
    void the_trace_is_the_ledger_and_the_stable_prefix_shows_up_as_cached_tokens() {
        String id = newTask("ISSUE-101", "ana");
        scriptDiscountInvestigation();
        scriptFinish("blocked");

        run(id);

        var calls = trace.events(id).stream().filter(e -> e.kind().equals("MODEL")).toList();
        assertThat(calls).hasSize(4);
        assertThat(calls.getFirst().cachedTokens()).isZero();
        for (int i = 1; i < calls.size(); i++) {
            // Append-only history: everything sent last time is a prefix of this call.
            assertThat(calls.get(i).cachedTokens()).isEqualTo(calls.get(i - 1).inputTokens());
        }
        assertThat(tasks.spentUsd(id)).isEqualTo(trace.summary(id).costUsd());
    }

    @Test
    void a_reservation_in_flight_counts_for_the_next_worker_and_a_lost_worker_cannot_reserve() {
        String id = newTask("ISSUE-101", "ana", new TaskIntake.Limits(null, null, null, 0.001));
        var first = tasks.claim(id, "worker-a", java.time.Duration.ofSeconds(30)).orElseThrow();
        var askA = new ModelRequest(new RunScope(id, first.attempt(), "worker-a", "main"), "turn",
                java.util.List.of(Message.user("x")), java.util.List.of(), 10, false);
        trace.reserve(askA, 0.0008); // worker-a's call is in flight...
        db.sql("update tasks set lease_until = now() - interval '1 second' where id = ?").param(id).update();
        pool.reapNow();                                                    // ...when its lease runs out
        var second = tasks.claim(id, "worker-b", java.time.Duration.ofSeconds(30)).orElseThrow();
        var askB = new ModelRequest(new RunScope(id, second.attempt(), "worker-b", "main"), "turn",
                java.util.List.of(Message.user("x")), java.util.List.of(), 10, false);

        // worker-b sees worker-a's reservation: two in-flight calls can't both fit under the cap.
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> trace.reserve(askB, 0.0008))
                .isInstanceOf(BudgetExceededException.class);
        // worker-a can't start another call at all.
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> trace.reserve(askA, 0.0001))
                .isInstanceOf(com.agenticsystemdesign.agentsandharnesses.task.LeaseLostException.class);
        // A reservation never settled (the process died) stays counted at its worst case.
        assertThat(tasks.spentUsd(id)).isEqualTo(0.0008);
    }

    @Test
    void retryable_provider_failures_are_retried_with_backoff() {
        String id = newTask("ISSUE-101", "ana");
        model.enqueue(r -> {
            throw ModelException.forStatus(503, java.time.Duration.ofMillis(10), "overloaded");
        });
        model.enqueueReply("done");

        run(id);

        assertThat(model.received()).hasSize(2);
        assertThat(task(id).turns()).isEqualTo(1);
    }
}
