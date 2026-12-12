package com.agenticsystemdesign.agentsandharnesses.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.agentsandharnesses.HarnessSmokeTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import com.agenticsystemdesign.agentsandharnesses.task.TaskIntake;
import java.util.List;
import tools.jackson.databind.json.JsonMapper;

/**
 * Hardening, not the lesson: the budget ledger across a lease handover, provider retries, the Anthropic adapter's
 * wire schema. The lesson's path is in src/test.
 */
class GatewayHardeningTest extends HarnessSmokeTest {

    @Test
    void aReservationInFlightCountsForTheNextWorkerAndALostWorkerCannotReserve() {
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
    void retryableProviderFailuresAreRetriedWithBackoff() {
        String id = newTask("ISSUE-101", "ana");
        model.enqueue(r -> {
            throw ModelException.forStatus(503, java.time.Duration.ofMillis(10), "overloaded");
        });
        model.enqueueReply("done");

        run(id);

        assertThat(model.received()).hasSize(2);
        assertThat(task(id).turns()).isEqualTo(1);
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void aClosedToolSchemaStaysClosedOnTheWire() {
        var tool = new ToolDefinition("read_file", "Read a file.", JSON.readTree("""
                {"type":"object","properties":{"path":{"type":"string"}},"required":["path"],
                 "additionalProperties":false}"""));
        var request = new ModelRequest(new RunScope("T-1", 1, "w", "main"), "turn",
                List.of(Message.system("s"), Message.user("u")), List.of(tool), 100, false);

        var params = new AnthropicModel(null, JSON, "claude-haiku-5-5", 8192).params(request);

        assertThat(params.tools().orElseThrow().getFirst().toString()).contains("additionalProperties=false");
    }
}
