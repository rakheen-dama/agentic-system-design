package com.agenticsystemdesign.agentsandharnesses.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.agentsandharnesses.Faults;
import com.agenticsystemdesign.agentsandharnesses.HarnessSmokeTest;
import com.agenticsystemdesign.agentsandharnesses.agent.SimulatedCrash;
import com.agenticsystemdesign.agentsandharnesses.task.TaskStatus;
import com.agenticsystemdesign.agentsandharnesses.trace.Trace;
import org.junit.jupiter.api.Test;

/** Component 3: a worker dies mid-run; its lease runs out; another worker carries on from the saved exchanges. */
class RecoverySmokeTest extends HarnessSmokeTest {

    @Test
    void another_worker_resumes_from_the_saved_conversation_without_redoing_the_work() {
        String id = newTask("ISSUE-101", "ana");
        scriptDiscountInvestigation();
        faults.apply(new Faults.Settings(null, null, "worker-a", 2, null));

        assertThatThrownBy(() -> run(id, "worker-a")).isInstanceOf(SimulatedCrash.class);

        var orphaned = task(id);
        assertThat(orphaned.status()).isEqualTo(TaskStatus.RUNNING); // nobody said goodbye
        assertThat(orphaned.leaseOwner()).isEqualTo("worker-a");
        assertThat(pool.reapNow()).isEmpty();                        // the lease hasn't run out yet
        db.sql("update tasks set lease_until = now() - interval '1 second' where id = ?").param(id).update();
        assertThat(pool.reapNow()).containsExactly(id);
        assertThat(task(id).status()).isEqualTo(TaskStatus.QUEUED);

        scriptDiscountFix();
        scriptFinish("done");
        run(id, "worker-b");

        var t = task(id);
        assertThat(t.status()).isEqualTo(TaskStatus.DONE);
        assertThat(t.verification()).isEqualTo("VERIFIED");
        assertThat(t.attempt()).isEqualTo(2);
        // worker-b's first call carried worker-a's two saved exchanges: the failing test and both file reads.
        var firstOnB = model.received().get(2);
        assertThat(toolResults(firstOnB, "run_tests")).hasSize(1);
        assertThat(toolResults(firstOnB, "read_file")).hasSize(2);
        // Nothing worker-a finished was run again.
        var tools = trace.events(id).stream().filter(e -> e.kind().equals("TOOL")).toList();
        assertThat(tools.stream().filter(e -> e.name().equals("read_file"))).hasSize(2)
                .allMatch(e -> e.worker().equals("worker-a"));
        assertThat(trace.events(id)).extracting(Trace.Event::name).contains("lease-expired");
        assertThat(t.turns()).isEqualTo(6);
        assertThat(trace.summary(id).workers()).isEqualTo(2); // worker-a and worker-b; the reaper is not a worker
    }
}
