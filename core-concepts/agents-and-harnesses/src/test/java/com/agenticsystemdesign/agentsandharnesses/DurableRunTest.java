package com.agenticsystemdesign.agentsandharnesses;

import static com.agenticsystemdesign.agentsandharnesses.support.ScriptedModel.call;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.agenticsystemdesign.agentsandharnesses.contracts.AgentRunWorkflow;
import com.agenticsystemdesign.agentsandharnesses.contracts.Decision;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunOutcome;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunView;
import com.agenticsystemdesign.agentsandharnesses.contracts.WorkspaceRef;
import com.agenticsystemdesign.agentsandharnesses.contracts.SnapshotHash;
import com.agenticsystemdesign.agentsandharnesses.support.DevServerTestSupport;
import com.agenticsystemdesign.agentsandharnesses.support.ScriptedModel;
import com.agenticsystemdesign.agentsandharnesses.support.Specs;
import com.agenticsystemdesign.agentsandharnesses.tools.WorkspaceTrees;
import io.temporal.api.enums.v1.PendingActivityState;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * C13, the durable run (component 2): the run is its Temporal history, not a process. When the worker running it
 * dies, another worker replays the history to where it was: every model turn and edit already done comes back from
 * the history and the run record, and only the call that was in flight runs again. The workspace was never on the
 * dead worker's disk: the new one rebuilds it from the base revision and the recorded edits, byte for byte. On the
 * dev server: only a real server hands a dead worker's runs to a new one.
 */
class DurableRunTest extends DevServerTestSupport {

    @Autowired WorkspaceTrees trees;

    @Test
    void whenTheWorkerDiesMidRunAnotherFinishesWithoutRedoingWork() {
        model.use(ScriptedModel.script()
                .call("read_file", "{\"path\":\"src/shop/DiscountPolicy.java\"}")
                .calls(call("edit_file", edit("new BigDecimal(\\\"10\\\")", "new BigDecimal(\\\"0.10\\\")")),
                        call("edit_file", edit("new BigDecimal(\\\"25\\\")", "new BigDecimal(\\\"0.25\\\")")))
                .call("run_tests", "{\"name_prefix\":\"checkout\"}")                 // the worker dies in here
                .finishes("SAVE10 and SAVE25 are fractions now, 0.10 and 0.25."));
        String runId = newTaskId();
        AgentRunWorkflow run = start(Specs.maintainerTask(runId, "ISSUE-101"));

        // The tests are running in the sandbox, on the worker that is about to die.
        await().atMost(Duration.ofMinutes(1)).pollInterval(Duration.ofMillis(50)).until(() ->
                model.requests(runId).size() == 3 && pendingActivities(runId).stream().anyMatch(a ->
                        a.getActivityType().getName().equals("ToolRun")
                                && a.getState() == PendingActivityState.PENDING_ACTIVITY_STATE_STARTED));
        String expectedHash = SnapshotHash.of("r1", trees.tree(new WorkspaceRef(runId, "r1", 2)));

        workers.kill();   // shutdownNow: no more polling, the test run interrupted mid-flight
        workers.start();  // a new worker process, with nothing cached

        RunView waiting = await().atMost(Duration.ofMinutes(3)).pollInterval(Duration.ofMillis(200))
                .ignoreExceptions()   // the first queries may still go to the dead worker
                .until(run::view, v -> v.phase() == RunView.Phase.AWAITING_APPROVAL
                        || v.phase() == RunView.Phase.FINISHED);
        assertThat(waiting.phase()).as("ended early: %s", waiting.outcome()).isEqualTo(RunView.Phase.AWAITING_APPROVAL);

        // Only the call in flight ran again: the test run's activity took a second attempt, on the new worker.
        assertThat(attempts(runId, "ToolRun")).containsExactly(1, 1, 1, 2);
        // Nothing done before the crash was done again: each model turn was scheduled once and asked once...
        assertThat(attempts(runId, "ModelNextTurn")).containsExactly(1, 1, 1, 1);
        assertThat(model.requests(runId)).hasSize(4);
        // ...and each edit was recorded once.
        assertThat(jdbc.sql("select count(*) from workspace_edits where run_id = ?").param(runId)
                .query(Integer.class).single()).isEqualTo(2);
        // The new worker rebuilt the same workspace from r1 + the recorded edits: the same bytes, the same hash.
        assertThat(waiting.workspace().editCount()).isEqualTo(2);
        assertThat(waiting.pendingProposal().snapshotHash()).isEqualTo(expectedHash);
        assertThat(waiting.pendingProposal().verdict().verified()).isTrue();

        run.decide(new Decision(expectedHash, Specs.ANA, true, "ship it"));
        assertThat(result(runId).status()).isEqualTo(RunOutcome.Status.DONE);
    }

    private static String edit(String oldText, String newText) {
        return "{\"path\":\"src/shop/DiscountPolicy.java\",\"old_text\":\"" + oldText + "\",\"new_text\":\""
                + newText + "\"}";
    }
}
