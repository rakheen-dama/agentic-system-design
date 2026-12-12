package com.agenticsystemdesign.agentsandharnesses.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.agentsandharnesses.HarnessSmokeTest;
import com.agenticsystemdesign.agentsandharnesses.gateway.Message;
import com.agenticsystemdesign.agentsandharnesses.gateway.RunScope;
import com.agenticsystemdesign.agentsandharnesses.gateway.ScriptedModel;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Component 2: the task store and the run log. Saved exchanges round-trip; writes are fenced by attempt. */
class RunLogSmokeTest extends HarnessSmokeTest {

    @Test
    void an_exchange_round_trips_with_its_tool_calls_and_ids() {
        String id = newTask("ISSUE-101", "ana");
        Task claimed = tasks.claim(id, "worker-a", Duration.ofSeconds(30)).orElseThrow();
        RunScope scope = new RunScope(id, claimed.attempt(), "worker-a", "main");
        var call = ScriptedModel.call("read_file", j("{'path':'src/shop/Checkout.java'}"));

        runLog.append(scope, List.of(Message.assistant("", List.of(call)), Message.toolResult(call, "1| package")));

        var loaded = runLog.load(id);
        assertThat(loaded).extracting(RunLog.Logged::seq).containsExactly(1, 2);
        assertThat(loaded.get(0).message().toolCalls().getFirst()).isEqualTo(call);
        assertThat(loaded.get(1).message().toolCallId()).isEqualTo(call.id());
    }

    @Test
    void a_worker_that_lost_its_lease_cannot_write() {
        String id = newTask("ISSUE-101", "ana");
        Task first = tasks.claim(id, "worker-a", Duration.ofSeconds(30)).orElseThrow();
        db.sql("update tasks set lease_until = now() - interval '1 second' where id = ?").param(id).update();
        pool.reapNow();
        Task second = tasks.claim(id, "worker-b", Duration.ofSeconds(30)).orElseThrow();
        assertThat(second.attempt()).isEqualTo(first.attempt() + 1);

        assertThatThrownBy(() -> runLog.append(new RunScope(id, first.attempt(), "worker-a", "main"),
                List.of(Message.user("late write from a zombie")))).isInstanceOf(LeaseLostException.class);
        assertThatThrownBy(() -> tasks.recordTurn(id, first.attempt(), 10)).isInstanceOf(LeaseLostException.class);
        runLog.append(new RunScope(id, second.attempt(), "worker-b", "main"), List.of(Message.user("ok")));
        assertThat(runLog.messages(id)).extracting(Message::content).containsExactly("ok");
    }
}
