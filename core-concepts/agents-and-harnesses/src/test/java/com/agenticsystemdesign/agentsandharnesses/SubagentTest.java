package com.agenticsystemdesign.agentsandharnesses;

import static com.agenticsystemdesign.agentsandharnesses.support.ScriptedModel.call;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.awaitility.Awaitility.await;

import com.agenticsystemdesign.agentsandharnesses.contracts.AgentRunWorkflow;
import com.agenticsystemdesign.agentsandharnesses.contracts.ChatMessage;
import com.agenticsystemdesign.agentsandharnesses.contracts.Decision;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunOutcome;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunView;
import com.agenticsystemdesign.agentsandharnesses.contracts.TaskSpec;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolDefinition;
import com.agenticsystemdesign.agentsandharnesses.support.HarnessTestSupport;
import com.agenticsystemdesign.agentsandharnesses.support.ScriptedModel;
import com.agenticsystemdesign.agentsandharnesses.support.Specs;
import io.temporal.api.enums.v1.EventType;
import io.temporal.api.enums.v1.ParentClosePolicy;
import io.temporal.client.WorkflowClient;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * C15, the subagent (component 10): the agent hands a question to a child workflow with read-only tools, its own turn
 * cap and a slice of the budget. The child reads the parent's workspace and can change nothing in it: even asked by
 * its model, an edit is refused before anything is scheduled. It returns findings (text, capped) and what it spent,
 * and the parent is charged exactly that, not the slice it set aside.
 */
class SubagentTest extends HarnessTestSupport {

    @Test
    void theSubagentReturnsFindingsNotFiles() {
        model.use(ScriptedModel.script()
                .call("investigate", "{\"question\":\"Where does the discount rate come from, and in what unit?\"}")
                .calls(call("edit_file", "{\"path\":\"src/shop/DiscountPolicy.java\","
                        + "\"old_text\":\"new BigDecimal(\\\"10\\\")\",\"new_text\":\"new BigDecimal(\\\"0.10\\\")\"}"),
                        call("edit_file", "{\"path\":\"src/shop/DiscountPolicy.java\","
                        + "\"old_text\":\"new BigDecimal(\\\"25\\\")\",\"new_text\":\"new BigDecimal(\\\"0.25\\\")\"}"))
                .finishes("The rates were percentages used as fractions; they are 0.10 and 0.25 now."));
        model.useForSubagents(ScriptedModel.script()
                .calls(call("read_file", "{\"path\":\"src/shop/DiscountPolicy.java\"}"),
                        call("search_code", "{\"query\":\"rateFor\"}"))
                .call("edit_file", "{\"path\":\"src/shop/DiscountPolicy.java\",\"action\":\"delete\"}")
                .says("DiscountPolicy.rateFor returns 10 for SAVE10 (a percentage), and Checkout.total uses it as a "
                        + "fraction: subtotal x (1 - 10)."));
        String runId = newTaskId();
        String childId = runId + "~investigate-1";
        TaskSpec spec = Specs.maintainerTask(runId, "ISSUE-101");
        AgentRunWorkflow run = newRun(runId);
        WorkflowClient.start(run::run, spec);

        RunView waiting = await().atMost(Duration.ofMinutes(3)).pollInterval(Duration.ofMillis(200))
                .until(run::view, v -> v.phase() == RunView.Phase.AWAITING_APPROVAL
                        || v.phase() == RunView.Phase.FINISHED);
        assertThat(waiting.phase()).as("ended early: %s", waiting.outcome()).isEqualTo(RunView.Phase.AWAITING_APPROVAL);

        // A child workflow with its own id, closed with its parent.
        var started = events(runId, EventType.EVENT_TYPE_START_CHILD_WORKFLOW_EXECUTION_INITIATED);
        assertThat(started).singleElement().satisfies(e -> {
            assertThat(e.getStartChildWorkflowExecutionInitiatedEventAttributes().getWorkflowId()).isEqualTo(childId);
            assertThat(e.getStartChildWorkflowExecutionInitiatedEventAttributes().getParentClosePolicy())
                    .isEqualTo(ParentClosePolicy.PARENT_CLOSE_POLICY_TERMINATE);
        });

        // Read-only: it was offered no tool that changes anything, and its edit was refused before scheduling (its
        // history has the two reads only). Nothing it did reached the workspace.
        List<ModelRequest> child = model.requests(childId);
        assertThat(child).hasSize(3).allSatisfy(r -> assertThat(r.subagent()).isTrue());
        assertThat(child.getFirst().tools()).extracting(ToolDefinition::name)
                .containsExactly("list_files", "read_file", "search_code", "read_artifact", "read_prod_logs");
        assertThat(resultFor(child.get(2).messages(), "call_2_1"))
                .isEqualTo("Refused: edit_file is not a tool of this run.");
        assertThat(events(childId, EventType.EVENT_TYPE_ACTIVITY_TASK_SCHEDULED).stream()
                .filter(e -> e.getActivityTaskScheduledEventAttributes().getActivityType().getName()
                        .equals("ToolRun"))).hasSize(2);
        assertThat(jdbc.sql("select count(*) from workspace_edits where run_id = ?").param(childId)
                .query(Integer.class).single()).isZero();

        // Findings, not files: the parent's investigate call is answered with the child's text.
        String findings = resultFor(model.requests(runId).get(1).messages(), "call_1_1");
        assertThat(findings).startsWith("Findings: DiscountPolicy.rateFor returns 10 for SAVE10")
                .contains("call_2_1 Refused: edit_file is not a tool of this run.");

        run.decide(new Decision(waiting.pendingProposal().snapshotHash(), Specs.ANA, true, "ship it"));
        RunOutcome outcome = result(runId);

        // The parent paid for its own calls plus what the child actually spent, well under the slice it set aside.
        assertThat(outcome.status()).isEqualTo(RunOutcome.Status.DONE);
        double parentCalls = modelSpend(runId);
        double childCalls = modelSpend(childId);
        double slice = 0.3 * spec.limits().budgetUsd();
        assertThat(childCalls).isPositive().isLessThan(slice);
        assertThat(outcome.spendUsd()).isCloseTo(parentCalls + childCalls, within(1e-5));
        assertThat(outcome.findings().notes()).anyMatch(n -> n.startsWith("investigate: Where does the discount"));
    }

    private double modelSpend(String runId) {
        return jdbc.sql("select coalesce(sum(cost_usd), 0) from trace_events where run_id = ? and kind = 'MODEL_CALL'")
                .param(runId).query(Double.class).single();
    }

    private static String resultFor(List<ChatMessage> messages, String callId) {
        return messages.stream().filter(m -> callId.equals(m.toolCallId())).findFirst().orElseThrow().content();
    }
}
