package com.agenticsystemdesign.agentsandharnesses.run;

import static com.agenticsystemdesign.agentsandharnesses.support.ScriptedModel.call;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.agenticsystemdesign.agentsandharnesses.contracts.AgentRunWorkflow;
import com.agenticsystemdesign.agentsandharnesses.contracts.Decision;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunOutcome;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunView;
import com.agenticsystemdesign.agentsandharnesses.support.DevServerTestSupport;
import com.agenticsystemdesign.agentsandharnesses.support.ScriptedModel;
import com.agenticsystemdesign.agentsandharnesses.support.Specs;
import io.temporal.api.enums.v1.EventType;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/**
 * H2: the dev server keeps its state in a SQLite file on a volume ({@code --db-filename}), so a run waiting for a
 * maintainer survives Temporal itself going away: the container is removed and a new one started on the same volume
 * (as {@code docker compose down} and {@code up} would). The app stays up; its client and workers reconnect.
 */
class TemporalRestartHardeningTest extends DevServerTestSupport {

    @Test
    void restartingTemporalItselfKeepsAWaitingRunWaiting() {
        model.use(ScriptedModel.script()
                .calls(call("edit_file", edit("10", "0.10")), call("edit_file", edit("25", "0.25")))
                .finishes("SAVE10 and SAVE25 are fractions now."));
        String runId = newTaskId();
        AgentRunWorkflow run = start(Specs.maintainerTask(runId, "ISSUE-101"));
        RunView waiting = awaitPhase(run, RunView.Phase.AWAITING_APPROVAL);
        String hash = waiting.pendingProposal().snapshotHash();
        int eventsBefore = history(runId).size();

        devServer.restart();

        // A new server process on the old database: the run is still there, still waiting for the same hash, on its
        // one approval timer, and nothing ran while the server was away.
        RunView after = awaitPhase(run, RunView.Phase.AWAITING_APPROVAL);
        assertThat(after.pendingProposal().snapshotHash()).isEqualTo(hash);
        assertThat(after.activeSeconds()).isEqualTo(waiting.activeSeconds());
        assertThat(openTimers(runId)).isEqualTo(1);
        assertThat(history(runId).stream().skip(eventsBefore)
                .filter(e -> e.getEventType() == EventType.EVENT_TYPE_ACTIVITY_TASK_SCHEDULED)).isEmpty();

        run.decide(new Decision(hash, Specs.ANA, true, "still good"));
        RunOutcome outcome = result(runId);
        assertThat(outcome.status()).isEqualTo(RunOutcome.Status.DONE);
        assertThat(outcome.summary()).contains("published " + hash);
    }

    private static String edit(String oldRate, String newRate) {
        return "{\"path\":\"src/shop/DiscountPolicy.java\",\"old_text\":\"new BigDecimal(\\\"" + oldRate
                + "\\\")\",\"new_text\":\"new BigDecimal(\\\"" + newRate + "\\\")\"}";
    }

    /** Polls the run's query until it shows {@code phase} (or ends): it fails while the server is still coming up. */
    private static RunView awaitPhase(AgentRunWorkflow run, RunView.Phase phase) {
        RunView view = await().atMost(Duration.ofMinutes(3)).pollInterval(Duration.ofMillis(250))
                .ignoreExceptions()
                .until(run::view, v -> v.phase() == phase || v.phase() == RunView.Phase.FINISHED);
        assertThat(view.phase()).as("ended early: %s", view.outcome()).isEqualTo(phase);
        return view;
    }
}
