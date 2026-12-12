package com.agenticsystemdesign.agentsandharnesses.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.agentsandharnesses.HarnessSmokeTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import com.agenticsystemdesign.agentsandharnesses.agent.AgentLoop;
import com.agenticsystemdesign.agentsandharnesses.gateway.Message;
import com.agenticsystemdesign.agentsandharnesses.gateway.RunScope;
import com.agenticsystemdesign.agentsandharnesses.gateway.ScriptedModel;
import java.nio.file.Files;
import java.time.Duration;
import java.util.List;

/**
 * Hardening, not the lesson: the run log's round trip, fencing by attempt (run log, workspace, findings), and an
 * issue's visibility failing closed. The lesson's path is in src/test.
 */
class TaskHardeningTest extends HarnessSmokeTest {

    @Test
    void anExchangeRoundTripsWithItsToolCallsAndIds() {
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
    void aWorkerThatLostItsLeaseCannotWriteToTheRunLog() {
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

    @Test
    void aTakeoverWaitsForAWriteInProgressAndThenFindsACurrentLease() throws Exception {
        String id = newTask("ISSUE-101", "ana");
        faults.pauseWrites(1500); // hold the write inside its lock: the window between "still mine" and the file write
        model.enqueue(r -> {
            // While the model "thinks", the lease runs out: without the lock, the reaper could take the task now.
            db.sql("update tasks set lease_until = now() - interval '1 second' where id = ?").param(id).update();
            return ScriptedModel.toolCalls(ScriptedModel.call("edit_file", "{\"path\":\"src/shop/DiscountPolicy.java\","
                    + "\"old_text\":\"" + FIX_OLD + "\",\"new_text\":\"" + FIX_NEW + "\"}"));
        });
        model.enqueueReply("done");
        var run = java.util.concurrent.CompletableFuture.supplyAsync(() -> run(id));
        for (int i = 0; i < 200 && !faults.insideWrite(); i++) {
            Thread.sleep(50);
        }
        assertThat(faults.insideWrite()).as("the edit is in progress").isTrue();

        long start = System.currentTimeMillis();
        var requeued = pool.reapNow(); // the reaper waits for the write's lock...

        assertThat(System.currentTimeMillis() - start).isGreaterThan(500);
        assertThat(requeued).isEmpty(); // ...and then sees the lease the write renewed
        assertThat(run.get(60, java.util.concurrent.TimeUnit.SECONDS)).isNotEqualTo(AgentLoop.Outcome.LOST);
        assertThat(Files.readString(workspace(id).resolve("src/shop/DiscountPolicy.java"))).contains(FIX_NEW);
    }

    @Test
    void aFindingFromAWorkerThatLostItsLeaseIsRefused() {
        String id = newTask("ISSUE-101", "ana");
        var first = tasks.claim(id, "worker-a", Duration.ofSeconds(30)).orElseThrow();
        db.sql("update tasks set attempt = attempt + 1 where id = ?").param(id).update(); // taken over

        assertThatThrownBy(() -> findings.add(id, first.attempt(), "late finding from the old attempt"))
                .isInstanceOf(LeaseLostException.class);
        assertThat(findings.of(id)).isEmpty();
    }

    @Test
    void aLateHeartbeatCannotReviveAnExpiredLease() {
        String id = newTask("ISSUE-101", "ana");
        var claimed = tasks.claim(id, "worker-a", Duration.ofSeconds(30)).orElseThrow();
        db.sql("update tasks set lease_until = now() - interval '1 second' where id = ?").param(id).update();

        assertThat(tasks.heartbeat(id, claimed.attempt(), Duration.ofSeconds(30))).isFalse();
        assertThat(pool.reapNow()).containsExactly(id);
    }

    private static Issue withVisibility(String v) {
        return new Issue("ISSUE-1", "t", "b", v, "r", "x");
    }

    @Test
    void anIssueIsPrivateOnlyIfItSaysSo() {
        assertThat(withVisibility("private").audience()).isEqualTo(Audience.PRIVATE);
        assertThat(withVisibility(" Private ").audience()).isEqualTo(Audience.PRIVATE);
        assertThat(withVisibility("public").audience()).isEqualTo(Audience.PUBLIC);
        assertThat(withVisibility("internal").audience()).isEqualTo(Audience.PUBLIC);
        assertThat(withVisibility(null).audience()).isEqualTo(Audience.PUBLIC);
    }
}
