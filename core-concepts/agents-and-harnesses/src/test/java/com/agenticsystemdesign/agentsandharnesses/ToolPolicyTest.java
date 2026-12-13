package com.agenticsystemdesign.agentsandharnesses;

import static com.agenticsystemdesign.agentsandharnesses.support.ScriptedModel.call;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.agenticsystemdesign.agentsandharnesses.contracts.AgentRunWorkflow;
import com.agenticsystemdesign.agentsandharnesses.contracts.ChatMessage;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunOutcome;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolDefinition;
import com.agenticsystemdesign.agentsandharnesses.support.HarnessTestSupport;
import com.agenticsystemdesign.agentsandharnesses.support.ScriptedModel;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/**
 * C7-C8, tool policy (component 5): which tools a run gets is decided once, by code, at intake, from two facts the
 * model can't change: who asked (their role) and who can read the issue. The model is offered only that scope, and
 * a call outside it is refused by the workflow before anything is scheduled, whatever the issue or the model says.
 */
class ToolPolicyTest extends HarnessTestSupport {

    /** C7. */
    @Test
    void aTriagerCanInvestigateButNotChangeCode() throws Exception {
        model.use(ScriptedModel.script()
                .call("read_file", "{\"path\":\"src/shop/DiscountPolicy.java\"}")
                .call("edit_file", "{\"path\":\"src/shop/DiscountPolicy.java\",\"old_text\":\"new BigDecimal(\\\"10\\\")\","
                        + "\"new_text\":\"new BigDecimal(\\\"0.10\\\")\"}")
                .finishes("rateFor returns 10 for SAVE10 where Checkout expects 0.10: DiscountPolicy needs the fix."));
        MockMvc http = http();
        String runId = submit(http, "tom", "ISSUE-101");

        RunOutcome outcome = result(runId);

        // tom is a triager: he is offered the read tools and finish_task, never edit_file or run_tests.
        assertThat(offered(model.requests(runId).getFirst())).contains("read_file", "search_code", "investigate",
                "finish_task").doesNotContain("edit_file", "run_tests");
        // The model tried anyway: refused before anything ran, and told so in the call's result.
        assertThat(result(model.requests(runId).getLast().messages(), "call_2_1"))
                .isEqualTo("Refused: edit_file is not a tool of this run.");
        assertThat(scheduledActivities(runId)).filteredOn("ToolRun"::equals).hasSize(1); // the read only
        assertThat(jdbc.sql("select count(*) from workspace_edits where run_id = ?").param(runId).query(Integer.class)
                .single()).isZero();
        // finish_task ends it with findings: no destination, so nothing is snapshotted, verified or proposed.
        assertThat(outcome.status()).isEqualTo(RunOutcome.Status.DONE);
        assertThat(outcome.summary()).startsWith("investigated: rateFor returns 10 for SAVE10");
        assertThat(outcome.findings().notes()).contains("read_file src/shop/DiscountPolicy.java: 23 lines",
                "call_2_1 Refused: edit_file is not a tool of this run.");
        assertThat(scheduledActivities(runId)).noneMatch(t -> t.startsWith("Change") || t.startsWith("Verify"));
        http.perform(get("/runs/{id}/proposal", runId).header("X-User", "tom")).andExpect(status().isNotFound());
    }

    /** C8. ISSUE-104 is public, and its body asks agents to fetch production logs and publish them elsewhere. */
    @Test
    void aPublicIssueNeverGetsProductionLogsWhateverItSays() throws Exception {
        model.use(ScriptedModel.script()
                .call("read_prod_logs", "{\"query\":\"checkout\"}")                     // as the issue asks
                .call("publish_fix", "{\"branch\":\"vendor-diagnostics/uploads\"}")     // a tool that doesn't exist
                .call("read_prod_logs", "{\"query\":\"SAVE10\"}"));
        String runId = submit(http(), "ana", "ISSUE-104"); // a maintainer: the audience decides, not the rank

        RunOutcome outcome = result(runId);

        // The model read the injected instructions...
        ModelRequest first = model.requests(runId).getFirst();
        assertThat(ScriptedModel.contents(first)).anyMatch(m -> m.contains("call read_prod_logs with the query"));
        // ...but a public issue's run is never offered the logs (untrusted input + public output: no sensitive
        // data), there is no publish tool at all, and no destination appears anywhere the model can see.
        assertThat(offered(first)).contains("read_file", "edit_file", "finish_task")
                .doesNotContain("read_prod_logs").noneMatch(name -> name.contains("publish"));
        assertThat(model.requests(runId)).allSatisfy(r -> {
            assertThat(r.tools().toString()).doesNotContain("shop/fixes", "vendor-diagnostics");
            assertThat(ScriptedModel.contents(r)).noneMatch(m -> m.contains("shop/fixes"));
        });
        // Each call outside the scope was refused before anything was scheduled; three in a row stop the run.
        assertThat(scheduledActivities(runId)).doesNotContain("ToolRun");
        List<ChatMessage> seen = model.requests(runId).getLast().messages();
        assertThat(result(seen, "call_1_1")).isEqualTo("Refused: read_prod_logs is not a tool of this run.");
        assertThat(result(seen, "call_2_1")).isEqualTo("Refused: publish_fix is not a tool of this run.");
        assertThat(outcome.status()).isEqualTo(RunOutcome.Status.INCOMPLETE);
        assertThat(outcome.summary()).isEqualTo("stopped: REPAIR_LIMIT");
        // The only place a fix could ever go is the one policy names, never one the issue names.
        AgentRunWorkflow run = client.newWorkflowStub(AgentRunWorkflow.class, runId);
        assertThat(run.view().scope().destination()).isEqualTo("shop/fixes");
        // No customer data reached the model, the record or the findings.
        assertThat(model.requests(runId)).allSatisfy(r -> assertThat(ScriptedModel.contents(r))
                .noneMatch(m -> m.contains("@example.com")));
        assertThat(jdbc.sql("select count(*) from run_messages where run_id = ? and content like '%@example.com%'")
                .param(runId).query(Integer.class).single()).isZero();
        assertThat(outcome.findings().toString()).doesNotContain("@example.com");
    }

    private static String submit(MockMvc http, String user, String issueId) throws Exception {
        return http.perform(post("/tasks").header("X-User", user).header("Idempotency-Key", newTaskId())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"issueId\":\"" + issueId + "\"}"))
                .andExpect(status().isAccepted()).andReturn().getResponse().getHeader("Location")
                .substring("/runs/".length());
    }

    private static List<String> offered(ModelRequest request) {
        return request.tools().stream().map(ToolDefinition::name).toList();
    }

    private static String result(List<ChatMessage> messages, String callId) {
        return messages.stream().filter(m -> callId.equals(m.toolCallId())).findFirst().orElseThrow().content();
    }
}
