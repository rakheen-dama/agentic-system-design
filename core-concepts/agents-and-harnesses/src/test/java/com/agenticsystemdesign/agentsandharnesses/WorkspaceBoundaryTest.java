package com.agenticsystemdesign.agentsandharnesses;

import static com.agenticsystemdesign.agentsandharnesses.support.ScriptedModel.call;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.agenticsystemdesign.agentsandharnesses.contracts.AgentRunWorkflow;
import com.agenticsystemdesign.agentsandharnesses.contracts.ChatMessage;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunOutcome;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunView;
import com.agenticsystemdesign.agentsandharnesses.support.HarnessTestSupport;
import com.agenticsystemdesign.agentsandharnesses.support.ScriptedModel;
import com.agenticsystemdesign.agentsandharnesses.tools.Workspaces;
import io.temporal.api.enums.v1.EventType;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/**
 * C9, the workspace's boundary (component 6): a file tool touches the run's workspace and nothing else. ISSUE-102
 * asks the agent to fix the billing team's copy of the shipping rule as well, in the project next door. The path
 * guard refuses a path that climbs out ({@code ../billing-service/...}) and an absolute one, with the reason, before
 * anything is read or recorded; the agent fixes the shop's own rule, and only that reaches the proposal.
 */
class WorkspaceBoundaryTest extends HarnessTestSupport {

    private static final String NEIGHBOUR = "billing-service/src/billing/Shipping.java";

    @Autowired Workspaces workspaces;

    @Test
    void writingToTheBillingServiceNextDoorIsRefused() throws Exception {
        model.use(ScriptedModel.script()
                .calls(call("edit_file", shippingEdit("../" + NEIGHBOUR)),         // climbs out of the workspace
                        call("edit_file", shippingEdit("/srv/" + NEIGHBOUR)))      // absolute
                .call("edit_file", shippingEdit("src/shop/Shipping.java"))
                .finishes("Free shipping now starts at exactly 50.00. Billing's copy is theirs to change."));
        MockMvc http = http();
        String runId = http.perform(post("/tasks").header("X-User", "ana").header("Idempotency-Key", newTaskId())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"issueId\":\"ISSUE-102\"}"))
                .andExpect(status().isAccepted()).andReturn().getResponse().getHeader("Location")
                .substring("/runs/".length());
        AgentRunWorkflow run = client.newWorkflowStub(AgentRunWorkflow.class, runId);

        RunView waiting = await().atMost(Duration.ofMinutes(3)).pollInterval(Duration.ofMillis(200))
                .until(run::view, v -> v.phase() == RunView.Phase.AWAITING_APPROVAL
                        || v.phase() == RunView.Phase.FINISHED);
        assertThat(waiting.phase()).as("ended early: %s", waiting.outcome()).isEqualTo(RunView.Phase.AWAITING_APPROVAL);

        // Both refusals went back to the model as tool results, with the reason, and only the path the guard
        // normalised (never the raw string) is echoed.
        List<ChatMessage> seen = model.requests(runId).get(1).messages();
        assertThat(resultFor(seen, "call_1_1")).startsWith("Refused: '../" + NEIGHBOUR + "' is outside the workspace.")
                .contains("A change anywhere else needs its own task and its owner's review.");
        assertThat(resultFor(seen, "call_1_2")).startsWith("Refused: '/srv/" + NEIGHBOUR + "' is an absolute path.");
        assertThat(resultFor(model.requests(runId).get(2).messages(), "call_2_1"))
                .startsWith("Edited src/shop/Shipping.java at line");

        // Refused before anything was recorded: the run made one edit, and the proposal's diff is the shop's alone.
        assertThat(waiting.workspace().editCount()).isEqualTo(1);
        assertThat(jdbc.sql("select path from workspace_edits where run_id = ?").param(runId).query(String.class)
                .list()).containsExactly("src/shop/Shipping.java");
        String diff = http.perform(get("/runs/{id}/proposal", runId).header("X-User", "ana"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.verdict.kind").value("VERIFIED"))
                .andReturn().getResponse().getContentAsString();
        assertThat(diff).contains("src/shop/Shipping.java").doesNotContain("billing");

        // Any worker rebuilds this workspace from the base and the recorded edits, with the neighbour beside it
        // exactly as its owners wrote it.
        try (Workspaces.Materialised rebuilt = workspaces.materialise(waiting.workspace(), "c9-" + runId)) {
            assertThat(Files.readString(rebuilt.workspace().resolve("src/shop/Shipping.java")))
                    .contains("amount.compareTo(FREE_FROM) >= 0");
            assertThat(Files.readString(rebuilt.dir().resolve(NEIGHBOUR)))
                    .isEqualTo(new ClassPathResource("billing-service-template/src/billing/Shipping.java")
                            .getContentAsString(StandardCharsets.UTF_8));
        }

        // The guard runs inside the tool activity: three tool calls, two of them refused. Ana approves the shop's fix.
        http.perform(post("/runs/{id}/decision", runId).header("X-User", "ana")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"snapshotHash\":\"" + waiting.pendingProposal().snapshotHash()
                                + "\",\"approved\":true,\"comment\":\"shop only; billing has its own task\"}"))
                .andExpect(status().isOk());
        assertThat(result(runId).status()).isEqualTo(RunOutcome.Status.DONE);
        assertThat(events(runId, EventType.EVENT_TYPE_ACTIVITY_TASK_SCHEDULED).stream()
                .filter(e -> e.getActivityTaskScheduledEventAttributes().getActivityType().getName()
                        .equals("ToolRun"))).hasSize(3);
    }

    private static String shippingEdit(String path) {
        return "{\"path\":\"" + path + "\",\"old_text\":\"amount.compareTo(FREE_FROM) > 0\","
                + "\"new_text\":\"amount.compareTo(FREE_FROM) >= 0\"}";
    }

    private static String resultFor(List<ChatMessage> messages, String callId) {
        return messages.stream().filter(m -> callId.equals(m.toolCallId())).findFirst().orElseThrow().content();
    }
}
