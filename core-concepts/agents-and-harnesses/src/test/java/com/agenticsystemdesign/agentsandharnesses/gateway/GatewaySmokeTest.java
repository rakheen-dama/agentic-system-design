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
