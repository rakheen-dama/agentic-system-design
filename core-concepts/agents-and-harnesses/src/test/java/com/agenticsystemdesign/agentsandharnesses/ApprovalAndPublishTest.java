package com.agenticsystemdesign.agentsandharnesses;

import static com.agenticsystemdesign.agentsandharnesses.support.ScriptedModel.call;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.agenticsystemdesign.agentsandharnesses.contracts.AgentRunWorkflow;
import com.agenticsystemdesign.agentsandharnesses.contracts.CodeHost;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunOutcome;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunView;
import com.agenticsystemdesign.agentsandharnesses.support.HarnessTestSupport;
import com.agenticsystemdesign.agentsandharnesses.support.PublishCrash;
import com.agenticsystemdesign.agentsandharnesses.support.ScriptedModel;
import io.temporal.api.common.v1.WorkflowExecution;
import io.temporal.api.enums.v1.EventType;
import io.temporal.api.history.v1.HistoryEvent;
import io.temporal.api.workflowservice.v1.DescribeWorkflowExecutionRequest;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/**
 * C11, approval and publish (component 9): the model has no publish tool. After {@code finish_task} the harness
 * freezes the workspace, verifies it with its own checks, and asks a maintainer about that exact hash. The run waits
 * on a durable timer, holding no worker. Ana's decision is an Update; the
 * publish is keyed by run and hash, so a publish that committed and then crashed is retried into the same single
 * publication.
 */
class ApprovalAndPublishTest extends HarnessTestSupport {

    @Autowired PublishCrash publishCrash;
    @Autowired CodeHost codeHost;

    @Test
    void theDiscountFixWaitsForAnaAndIsPublishedExactlyOnce() throws Exception {
        model.use(ScriptedModel.script()
                .call("read_file", "{\"path\":\"src/shop/DiscountPolicy.java\"}")
                .calls(call("edit_file", edit("new BigDecimal(\\\"10\\\")", "new BigDecimal(\\\"0.10\\\")")),
                        call("edit_file", edit("new BigDecimal(\\\"25\\\")", "new BigDecimal(\\\"0.25\\\")")))
                .finishes("SAVE10 and SAVE25 were percentages used as fractions; they are 0.10 and 0.25 now."));
        MockMvc http = http();
        String base = codeHost.head("shop/fixes");
        String runId = http.perform(post("/tasks").header("X-User", "ana").header("Idempotency-Key", newTaskId())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"issueId\":\"ISSUE-101\"}"))
                .andExpect(status().isAccepted()).andReturn().getResponse().getHeader("Location")
                .substring("/runs/".length());
        AgentRunWorkflow run = client.newWorkflowStub(AgentRunWorkflow.class, runId);

        // Verified by the harness's own checks, in the sandbox, then proposed: one hash, one base, one diff.
        RunView waiting = await().atMost(Duration.ofMinutes(3)).pollInterval(Duration.ofMillis(200))
                .until(run::view, v -> v.phase() == RunView.Phase.AWAITING_APPROVAL
                        || v.phase() == RunView.Phase.FINISHED);
        assertThat(waiting.phase()).as("ended early: %s", waiting.outcome()).isEqualTo(RunView.Phase.AWAITING_APPROVAL);
        String hash = waiting.pendingProposal().snapshotHash();
        assertThat(waiting.pendingProposal().baseRevision()).isEqualTo(base);
        assertThat(waiting.pendingProposal().verdict().verified()).isTrue();
        assertThat(waiting.workspace().editCount()).isEqualTo(2);
        http.perform(get("/runs/{id}/proposal", runId).header("X-User", "ana")).andExpect(status().isOk())
                .andExpect(jsonPath("$.snapshotHash").value(hash))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.verdict.kind").value("VERIFIED"))
                .andExpect(jsonPath("$.diff").value(containsString("+            \"SAVE10\", new BigDecimal(\"0.10\"),")));

        // Waiting is one durable timer and nothing running: no activity pending, no worker held. (Restarting the
        // workers mid-wait needs a real server: the in-memory test server never moves a dead worker's sticky tasks.)
        assertThat(openTimers(runId)).isEqualTo(1);
        assertThat(pendingActivities(runId)).isZero();

        // Ana approves that hash (an Update); the publish commits, then its worker "dies" before reporting back.
        publishCrash.crashOnceAfterCommit();
        http.perform(post("/runs/{id}/decision", runId).header("X-User", "ana")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"snapshotHash\":\"" + hash + "\",\"approved\":true,\"comment\":\"ship it\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.next").value("publishing"));

        RunOutcome outcome = result(runId);

        assertThat(outcome.status()).isEqualTo(RunOutcome.Status.DONE);
        assertThat(outcome.summary()).contains("published " + hash).contains("approved by ana");
        assertThat(events(runId, EventType.EVENT_TYPE_WORKFLOW_EXECUTION_UPDATE_ACCEPTED)).hasSize(1);
        // Retried after the crash (attempt 2), and still exactly one publication, now the branch's head.
        assertThat(publishAttempt(runId)).isEqualTo(2);
        List<String> revisions = jdbc.sql("select revision from publications where run_id = ?").param(runId)
                .query(String.class).list();
        assertThat(revisions).hasSize(1);
        assertThat(codeHost.head("shop/fixes")).isEqualTo(revisions.getFirst());
        assertThat(codeHost.revision(revisions.getFirst()).files().get("src/shop/DiscountPolicy.java"))
                .contains("\"SAVE25\", new BigDecimal(\"0.25\")");
        http.perform(get("/runs/{id}/proposal", runId).header("X-User", "ana")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUBLISHED"))
                .andExpect(jsonPath("$.decidedBy").value("ana"));
    }

    private static String edit(String oldText, String newText) {
        return "{\"path\":\"src/shop/DiscountPolicy.java\",\"old_text\":\"" + oldText + "\",\"new_text\":\""
                + newText + "\"}";
    }

    private long openTimers(String runId) {
        return events(runId, EventType.EVENT_TYPE_TIMER_STARTED).size()
                - events(runId, EventType.EVENT_TYPE_TIMER_FIRED).size()
                - events(runId, EventType.EVENT_TYPE_TIMER_CANCELED).size();
    }

    private int pendingActivities(String runId) {
        return client.getWorkflowServiceStubs().blockingStub().describeWorkflowExecution(
                DescribeWorkflowExecutionRequest.newBuilder()
                        .setNamespace(client.getOptions().getNamespace())
                        .setExecution(WorkflowExecution.newBuilder().setWorkflowId(runId))
                        .build())
                .getPendingActivitiesCount();
    }

    /** The attempt that completed the publish activity (the history records the last attempt's start). */
    private int publishAttempt(String runId) {
        long scheduled = events(runId, EventType.EVENT_TYPE_ACTIVITY_TASK_SCHEDULED).stream()
                .filter(e -> e.getActivityTaskScheduledEventAttributes().getActivityType().getName()
                        .equals("ChangePublish"))
                .mapToLong(HistoryEvent::getEventId).findFirst().orElseThrow();
        return events(runId, EventType.EVENT_TYPE_ACTIVITY_TASK_STARTED).stream()
                .filter(e -> e.getActivityTaskStartedEventAttributes().getScheduledEventId() == scheduled)
                .findFirst().orElseThrow().getActivityTaskStartedEventAttributes().getAttempt();
    }
}
