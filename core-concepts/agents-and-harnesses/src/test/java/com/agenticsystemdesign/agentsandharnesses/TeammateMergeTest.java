package com.agenticsystemdesign.agentsandharnesses;

import static com.agenticsystemdesign.agentsandharnesses.support.ScriptedModel.call;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.agenticsystemdesign.agentsandharnesses.contracts.AgentRunWorkflow;
import com.agenticsystemdesign.agentsandharnesses.contracts.CodeHost;
import com.agenticsystemdesign.agentsandharnesses.contracts.CodeRevision;
import com.agenticsystemdesign.agentsandharnesses.contracts.Proposal;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunOutcome;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunView;
import com.agenticsystemdesign.agentsandharnesses.support.HarnessTestSupport;
import com.agenticsystemdesign.agentsandharnesses.support.ScriptedModel;
import io.temporal.api.enums.v1.EventType;
import java.time.Duration;
import java.util.Map;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * C12, approval is bound to what was approved (component 9): ana approves a hash on a base. If a teammate merges
 * into the branch while the proposal waits, publishing that hash would put on the branch a tree nobody reviewed, so
 * the code host's compare-and-set refuses it (BASE_MOVED). The run replays its recorded edits onto the new head,
 * verifies again, and asks ana about the new hash. Her approval of the old one is now refused by the Update's
 * validator, which leaves nothing in the history.
 */
class TeammateMergeTest extends HarnessTestSupport {

    @Autowired CodeHost codeHost;

    @Test
    void aTeammatesMergeBeforePublishingMeansAskingAgain() throws Exception {
        model.use(ScriptedModel.script()
                .call("read_file", "{\"path\":\"src/shop/DiscountPolicy.java\"}")
                .calls(call("edit_file", edit("new BigDecimal(\\\"10\\\")", "new BigDecimal(\\\"0.10\\\")")),
                        call("edit_file", edit("new BigDecimal(\\\"25\\\")", "new BigDecimal(\\\"0.25\\\")")))
                .finishes("SAVE10 and SAVE25 were percentages used as fractions; they are 0.10 and 0.25 now."));
        MockMvc http = http();
        String runId = http.perform(post("/tasks").header("X-User", "ana").header("Idempotency-Key", newTaskId())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"issueId\":\"ISSUE-101\"}"))
                .andExpect(status().isAccepted()).andReturn().getResponse().getHeader("Location")
                .substring("/runs/".length());
        AgentRunWorkflow run = client.newWorkflowStub(AgentRunWorkflow.class, runId);
        Proposal first = awaitProposal(run, p -> true);

        // While it waits, a teammate merges an unrelated change: the branch's head is no longer ana's base.
        http.perform(post("/demo/code-host/merge").header("X-User", "ana").param("touch", "unrelated")).andExpect(status().isOk())
                .andExpect(jsonPath("$.previousHead").value(first.baseRevision()));
        String teammatesHead = codeHost.head("shop/fixes");

        // Ana approves what she reviewed. The publish finds the base moved, and the run asks again: the same edits
        // replayed on the teammate's head, verified again, under a new hash.
        decide(http, runId, first.snapshotHash(), true).andExpect(status().isOk());
        Proposal second = awaitProposal(run, p -> !p.snapshotHash().equals(first.snapshotHash()));
        assertThat(second.baseRevision()).isEqualTo(teammatesHead);
        assertThat(second.verdict().verified()).isTrue();
        assertThat(run.view().workspace().editCount()).isEqualTo(2);
        assertThat(jdbc.sql("select count(*) from publications where run_id = ?").param(runId).query(Integer.class)
                .single()).isZero();

        // The same approval sent again is a retry (the Update's id is hash, decider and answer): it gets its first
        // answer back and changes nothing. Any other decision on the old hash is refused by the validator, with the
        // reason, and never reaches the history.
        decide(http, runId, first.snapshotHash(), true).andExpect(status().isOk());
        decide(http, runId, first.snapshotHash(), false).andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(containsString("the pending proposal is "
                        + second.snapshotHash() + ", not " + first.snapshotHash())));
        assertThat(events(runId, EventType.EVENT_TYPE_WORKFLOW_EXECUTION_UPDATE_ACCEPTED)).hasSize(1);

        decide(http, runId, second.snapshotHash(), true).andExpect(status().isOk());
        RunOutcome outcome = result(runId);

        assertThat(outcome.status()).isEqualTo(RunOutcome.Status.DONE);
        assertThat(outcome.summary()).contains("published " + second.snapshotHash());
        assertThat(outcome.findings().notes()).contains("base moved from " + first.baseRevision() + " to "
                + teammatesHead + "; rebasing and verifying again");
        assertThat(events(runId, EventType.EVENT_TYPE_WORKFLOW_EXECUTION_UPDATE_ACCEPTED)).hasSize(2);
        assertThat(activityCounts(runId)).containsEntry("ChangePublish", 2L).containsEntry("ChangeRebase", 1L)
                .containsEntry("VerifyVerify", 2L);

        // On the branch: the teammate's change and ana's fix together, the second hash's tree on top of the merge.
        String published = codeHost.head("shop/fixes");
        CodeRevision revision = codeHost.revision(published);
        assertThat(revision.parent()).isEqualTo(teammatesHead);
        assertThat(revision.files().get("src/shop/Invoice.java")).contains("(wording agreed with finance)");
        assertThat(revision.files().get("src/shop/DiscountPolicy.java")).contains("\"SAVE10\", new BigDecimal(\"0.10\")");
        assertThat(jdbc.sql("select snapshot_hash, status from proposals where run_id = ?").param(runId)
                .query((rs, row) -> Map.entry(rs.getString(1), rs.getString(2))).list())
                .containsExactlyInAnyOrder(Map.entry(first.snapshotHash(), "SUPERSEDED"),
                        Map.entry(second.snapshotHash(), "PUBLISHED"));
    }

    private static Proposal awaitProposal(AgentRunWorkflow run, Predicate<Proposal> which) {
        RunView view = await().atMost(Duration.ofMinutes(3)).pollInterval(Duration.ofMillis(200))
                .until(run::view, v -> v.phase() == RunView.Phase.FINISHED
                        || v.phase() == RunView.Phase.AWAITING_APPROVAL && which.test(v.pendingProposal()));
        assertThat(view.phase()).as("ended early: %s", view.outcome()).isEqualTo(RunView.Phase.AWAITING_APPROVAL);
        return view.pendingProposal();
    }

    private static ResultActions decide(MockMvc http, String runId, String hash, boolean approved) throws Exception {
        return http.perform(post("/runs/{id}/decision", runId).header("X-User", "ana")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"snapshotHash\":\"" + hash + "\",\"approved\":" + approved
                        + ",\"comment\":\"ship it\"}"));
    }

    private Map<String, Long> activityCounts(String runId) {
        return events(runId, EventType.EVENT_TYPE_ACTIVITY_TASK_SCHEDULED).stream()
                .collect(Collectors.groupingBy(e -> e.getActivityTaskScheduledEventAttributes().getActivityType()
                        .getName(), Collectors.counting()));
    }

    private static String edit(String oldText, String newText) {
        return "{\"path\":\"src/shop/DiscountPolicy.java\",\"old_text\":\"" + oldText + "\",\"new_text\":\""
                + newText + "\"}";
    }
}
